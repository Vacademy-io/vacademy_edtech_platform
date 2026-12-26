// src/hooks/useEngageSession.ts
import { useState, useEffect, useRef, useCallback } from 'react';
import { toast } from 'sonner';
import { type SessionDetailsResponse, type SseEventData, type UserSession, type Slide, type WordCloudSnapshot, type GameEvent, isSessionEnded } from '@/types';
import { BASE_URL } from '@/config/baseUrl';
import { computeClockOffset, fetchUpdatedDetails, mergeSessionDetails } from '@/services/engageApi';
import { EMPTY_GAME_STATE, applyGameEvent, hasGameSlideFields, isGameShowSession, readGameSlide, storeSessionAvatar } from '@/lib/gameShow';

const SSE_BASE_URL = `${BASE_URL}/community-service/engage/learner`;
const MAX_RECONNECT_ATTEMPTS = 15;
const INITIAL_RECONNECT_DELAY_MS = 1000; // 1 second
const CLIENT_HEARTBEAT_INTERVAL_MS = 30000; // 30 seconds
// After a short trip away with the stream still open, skip the catch-up fetch (keeps load down)
const MIN_HIDDEN_DURATION_FOR_SYNC_MS = 3000; // 3 seconds

interface UseEngageSessionProps {
  inviteCode: string;
  username: string;
  participantToken: string | null;
  initialSessionData: SessionDetailsResponse;
  initialClockOffsetMs?: number;
}

const findSlideByOrder = (data: SessionDetailsResponse | null, order: number | null | undefined): Slide | null => {
  if (!data?.slides || !Array.isArray(data.slides.added_slides) || order === null || order === undefined) return null;
  return data.slides.added_slides.find(s => s.slide_order === order) || null;
};

export const useEngageSession = ({
  inviteCode,
  username,
  participantToken,
  initialSessionData,
  initialClockOffsetMs = 0,
}: UseEngageSessionProps) => {
  const [sessionState, setSessionState] = useState<UserSession>({
    username,
    inviteCode,
    sessionId: initialSessionData.session_id,
    sessionData: initialSessionData,
    currentSlide: findSlideByOrder(initialSessionData, initialSessionData.current_slide_index),
    participantToken,
    sseStatus: isSessionEnded(initialSessionData.session_status) ? 'disconnected' : 'connecting',
    error: null,
    clockOffsetMs: initialClockOffsetMs,
    sessionReplaced: false,
    notJoined: false,
  });

  const eventSourceRef = useRef<EventSource | null>(null);
  const reconnectAttemptsRef = useRef(0);
  const reconnectTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const clientHeartbeatTimerRef = useRef<ReturnType<typeof setInterval> | null>(null);
  // Use a ref for sessionId so connectSse never needs it as a reactive dep
  const sessionIdRef = useRef(initialSessionData.session_id);
  // Track when the tab was last hidden
  const tabHiddenAtRef = useRef<number | null>(null);
  // Track whether a visibility-triggered reconnect is already in progress
  const isReconnectingFromVisibilityRef = useRef(false);
  // Set once the session has ended or this tab was replaced: nothing may reconnect after that
  const stoppedRef = useRef(isSessionEnded(initialSessionData.session_status));
  // seq of the last CURRENT_SLIDE applied; older events are ignored
  const lastSeqRef = useRef(-1);
  // Lets the scheduled reconnect call the latest connectSse without a self-reference
  const connectSseRef = useRef<() => void>(() => {});
  // False after unmount: an async reconnect that was mid-fetch must not open a stream for a gone view
  const mountedRef = useRef(false);
  // Latest session status, read by event handlers for one-off toasts
  const sessionStatusRef = useRef(initialSessionData.session_status);
  useEffect(() => {
    if (sessionState.sessionData?.session_status) sessionStatusRef.current = sessionState.sessionData.session_status;
  }, [sessionState.sessionData?.session_status]);
  // Game Show phones skip the info toasts (the themed screens show the same thing)
  const isGameShowRef = useRef(isGameShowSession(initialSessionData));
  useEffect(() => {
    isGameShowRef.current = isGameShowSession(sessionState.sessionData);
  }, [sessionState.sessionData]);

  const updateSessionState = useCallback((updates: Partial<UserSession>) => {
    setSessionState(prev => ({ ...prev, ...updates }));
  }, []);

  const authQuery = useCallback(() => {
    const params = new URLSearchParams({ username });
    if (participantToken) params.set('participant_token', participantToken);
    return params.toString();
  }, [username, participantToken]);

  /** Close the stream and clear every timer (heartbeat + pending reconnect). */
  const stopConnection = useCallback(() => {
    if (eventSourceRef.current) {
      eventSourceRef.current.close();
      eventSourceRef.current = null;
    }
    if (clientHeartbeatTimerRef.current) {
      clearInterval(clientHeartbeatTimerRef.current);
      clientHeartbeatTimerRef.current = null;
    }
    if (reconnectTimerRef.current) {
      clearTimeout(reconnectTimerRef.current);
      reconnectTimerRef.current = null;
    }
  }, []);

  /** The session is over: stop for good and show the end screen. */
  const markEnded = useCallback((fresh?: Partial<SessionDetailsResponse> | null) => {
    const alreadyStopped = stoppedRef.current;
    stoppedRef.current = true;
    stopConnection();
    setSessionState(prev => {
      const base = prev.sessionData ? mergeSessionDetails(prev.sessionData, fresh) : prev.sessionData;
      const status = fresh?.session_status && isSessionEnded(fresh.session_status)
        ? fresh.session_status
        : (base && isSessionEnded(base.session_status) ? base.session_status : 'ENDED');
      return {
        ...prev,
        sessionData: base ? { ...base, session_status: status } : base,
        sseStatus: 'disconnected',
        error: null,
      };
    });
    if (!alreadyStopped) {
      toast.dismiss();
      toast.info("Session Ended", { description: "The session has concluded." });
    }
  }, [stopConnection]);

  const sendClientHeartbeat = useCallback(async () => {
    if (!sessionIdRef.current || !username || stoppedRef.current) return;
    const heartbeatUrl = `${SSE_BASE_URL}/${sessionIdRef.current}/heartbeat?${authQuery()}`;
    try {
      await fetch(heartbeatUrl, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({}),
      });
    } catch (error) {
      console.error('[SSE] Error sending client heartbeat:', error);
    }
  }, [username, authQuery]);

  /**
   * Fetch the latest session state from the backend and apply it.
   * Used after update_slides and whenever we reconnect, to catch up on missed slides or the end.
   * A CURRENT_SLIDE that arrives while the request is in flight wins over the fetched slide index.
   */
  const syncSessionState = useCallback(async (): Promise<'ok' | 'ended' | 'failed'> => {
    if (!sessionIdRef.current || stoppedRef.current) return 'failed';
    const seqAtStart = lastSeqRef.current;
    const result = await fetchUpdatedDetails(sessionIdRef.current);
    if (stoppedRef.current) return 'ended';
    if (result.kind === 'ended') {
      markEnded(result.data);
      return 'ended';
    }
    if (result.kind === 'failed') return 'failed';

    const fresh = result.data;
    setSessionState(prev => {
      let merged = prev.sessionData ? mergeSessionDetails(prev.sessionData, fresh) : fresh;
      const newerLiveEvent = lastSeqRef.current !== seqAtStart;
      if (newerLiveEvent && prev.sessionData) {
        // Keep the slide the live stream moved us to during the fetch (L13)
        merged = {
          ...merged,
          session_status: merged.session_status === 'INIT' ? prev.sessionData.session_status : merged.session_status,
          current_slide_index: prev.sessionData.current_slide_index,
          slide_start_timestamp: prev.sessionData.slide_start_timestamp,
          default_seconds_for_question: prev.sessionData.default_seconds_for_question,
        };
      }
      return {
        ...prev,
        sessionData: merged,
        currentSlide: findSlideByOrder(merged, merged.current_slide_index),
        clockOffsetMs: result.clockOffsetMs !== 0 ? result.clockOffsetMs : prev.clockOffsetMs,
      };
    });
    return 'ok';
  }, [markEnded]);

  const connectSse = useCallback(() => {
    if (stoppedRef.current) return;
    if (!username || !sessionIdRef.current) {
      updateSessionState({ error: "Missing username or session ID for SSE connection.", sseStatus: 'error' });
      return;
    }

    // Clear any existing client heartbeat timer
    if (clientHeartbeatTimerRef.current) {
      clearInterval(clientHeartbeatTimerRef.current);
      clientHeartbeatTimerRef.current = null;
    }

    // Close existing EventSource if any
    if (eventSourceRef.current) {
      eventSourceRef.current.close();
      eventSourceRef.current = null;
    }

    const sseUrl = `${SSE_BASE_URL}/${sessionIdRef.current}?${authQuery()}`;
    const newEventSource = new EventSource(sseUrl, { withCredentials: false });
    eventSourceRef.current = newEventSource;
    updateSessionState({ sseStatus: 'connecting' });

    newEventSource.onopen = () => {
      if (eventSourceRef.current !== newEventSource) return;
      reconnectAttemptsRef.current = 0;
      updateSessionState({ sseStatus: 'connected', error: null });
      if (!isGameShowRef.current) {
        toast.info("Live Connection Active", { description: "Receiving real-time updates.", duration: 2000 });
      }
      sendClientHeartbeat();
      if (clientHeartbeatTimerRef.current) clearInterval(clientHeartbeatTimerRef.current);
      clientHeartbeatTimerRef.current = setInterval(sendClientHeartbeat, CLIENT_HEARTBEAT_INTERVAL_MS);
    };

    newEventSource.onerror = (errorEvent) => {
      // A stale stream we already replaced, or a session that is over / taken by another tab
      if (eventSourceRef.current !== newEventSource) return;
      newEventSource.close();
      if (stoppedRef.current) return;
      console.error("[SSE] Error occurred with EventSource:", errorEvent);

      // If the tab is currently hidden (backgrounded), don't burn through
      // reconnection attempts — just mark as reconnecting and wait for the
      // visibility-change handler to reconnect when the user returns.
      if (document.hidden) {
        updateSessionState({ sseStatus: 'reconnecting', error: 'Connection paused while the tab is in the background.' });
        return;
      }

      if (reconnectAttemptsRef.current < MAX_RECONNECT_ATTEMPTS) {
        reconnectAttemptsRef.current++;
        const delay = Math.min(INITIAL_RECONNECT_DELAY_MS * Math.pow(2, reconnectAttemptsRef.current), 30000);
        updateSessionState({ sseStatus: 'reconnecting', error: `Connection lost. Reconnecting (${reconnectAttemptsRef.current}/${MAX_RECONNECT_ATTEMPTS})...` });
        if (reconnectTimerRef.current) clearTimeout(reconnectTimerRef.current);
        reconnectTimerRef.current = setTimeout(async () => {
          reconnectTimerRef.current = null;
          // A stream that won't come back may mean the class ended or the server forgot it (C8)
          const synced = await syncSessionState();
          if (synced === 'ended' || stoppedRef.current || !mountedRef.current) return;
          // The tab-visible / back-online handler already opened a new stream during the fetch
          const current = eventSourceRef.current;
          if (current && current !== newEventSource && current.readyState !== EventSource.CLOSED) return;
          connectSseRef.current();
        }, delay);
      } else {
        syncSessionState().then((synced) => {
          if (synced === 'ended' || stoppedRef.current || !mountedRef.current) return;
          console.error("[SSE] Max reconnection attempts reached. Giving up.");
          updateSessionState({ sseStatus: 'error', error: "Could not reconnect to the live session. Please check your connection and try again." });
          toast.error("Connection Failed", { description: "Could not reconnect to the session after multiple attempts." });
          stopConnection();
        });
      }
    };

    // Specific event listener for 'session_event_learner'
    const sessionEventListener = (event: MessageEvent) => {
      let eventData: SseEventData;
      try {
        eventData = JSON.parse(event.data) as SseEventData;
      } catch (e) {
        console.error("[SSE] Error parsing 'session_event_learner' data:", e);
        return;
      }

      // Drop slide moves that are older than the last one we applied (C3 / L13)
      if (eventData.type === 'CURRENT_SLIDE' && typeof eventData.seq === 'number') {
        if (eventData.seq < lastSeqRef.current) return;
        lastSeqRef.current = eventData.seq;
      }
      const clockOffsetMs = computeClockOffset(eventData.serverTime);

      if (eventData.status && isSessionEnded(eventData.status)) {
        markEnded({ session_status: eventData.status });
        return;
      }

      const hasSlideIndex = eventData.currentSlideIndex !== undefined && eventData.currentSlideIndex !== null;
      if (hasSlideIndex) {
        // Clear all toasts from the previous slide (e.g., "No more attempts", "Time's up")
        toast.dismiss();
      }
      if (sessionStatusRef.current === 'INIT' && (eventData.type === 'CURRENT_SLIDE' || eventData.status === 'STARTED' || eventData.status === 'LIVE')) {
        sessionStatusRef.current = 'STARTED';
        if (!isGameShowRef.current) {
          toast.success("Session Started!", { description: "The presentation is now live." });
        }
      }

      setSessionState((prev: UserSession) => {
        let newSessionData = prev.sessionData;
        let newCurrentSlide = prev.currentSlide;
        let error = prev.error;

        // If this is a CURRENT_SLIDE event and the session is still in INIT,
        // implicitly move it to STARTED state to show the slide.
        if (eventData.type === "CURRENT_SLIDE" && newSessionData?.session_status === "INIT") {
          newSessionData = { ...newSessionData, session_status: "STARTED" };
        }

        if (eventData.status && newSessionData) {
          newSessionData = { ...newSessionData, session_status: eventData.status };
        }

        if (hasSlideIndex && newSessionData && newSessionData.slides && Array.isArray(newSessionData.slides.added_slides)) {
          const sameSlide = newSessionData.current_slide_index === eventData.currentSlideIndex;
          const startTs = eventData.slideStartTimestamp && eventData.slideStartTimestamp > 0
            ? eventData.slideStartTimestamp
            : (sameSlide ? newSessionData.slide_start_timestamp : null);
          newSessionData = {
            ...newSessionData,
            current_slide_index: eventData.currentSlideIndex as number,
            slide_start_timestamp: startTs,
            default_seconds_for_question: eventData.defaultSecondsForQuestion ?? newSessionData.default_seconds_for_question,
          };
          newCurrentSlide = findSlideByOrder(newSessionData, eventData.currentSlideIndex);
        }

        if (eventData.slide_data) {
          newCurrentSlide = eventData.slide_data;
          if (newSessionData && newSessionData.slides.added_slides) {
            const slideIdx = newSessionData.slides.added_slides.findIndex((s: Slide) => s.id === eventData.slide_data!.id);
            if (slideIdx !== -1) {
              // Create a new array to avoid direct state mutation
              const updatedSlides = [...newSessionData.slides.added_slides];
              updatedSlides[slideIdx] = eventData.slide_data;
              newSessionData = {
                ...newSessionData,
                slides: { ...newSessionData.slides, added_slides: updatedSlides },
              };
            }
          }
        }

        if (eventData.type === 'ERROR') {
          error = eventData.message || "An error occurred in the session.";
        }

        // Game Show: answer open time, question n of N and phase of this slide (absent in CLASSIC)
        let game = prev.game;
        if (eventData.type === 'CURRENT_SLIDE' && hasSlideIndex && hasGameSlideFields(eventData)) {
          game = { ...(game ?? EMPTY_GAME_STATE), slide: readGameSlide(eventData, eventData.currentSlideIndex as number) };
        }

        return {
          ...prev,
          sessionData: newSessionData,
          currentSlide: newCurrentSlide,
          error,
          clockOffsetMs: clockOffsetMs !== 0 ? clockOffsetMs : prev.clockOffsetMs,
          game,
        };
      });
    };
    newEventSource.addEventListener('session_event_learner', sessionEventListener);

    const sessionEndListener = () => markEnded();
    newEventSource.addEventListener('session_end', sessionEndListener);

    // Another tab or device joined with this name: stop here and don't fight over the stream (C3)
    const sessionReplacedListener = () => {
      stoppedRef.current = true;
      stopConnection();
      toast.dismiss();
      updateSessionState({ sessionReplaced: true, sseStatus: 'disconnected', error: null });
    };
    newEventSource.addEventListener('session_replaced', sessionReplacedListener);

    // The server does not recognise this name + token: retrying can never work, send them back to join
    const notJoinedListener = () => {
      stoppedRef.current = true;
      stopConnection();
      toast.dismiss();
      updateSessionState({ notJoined: true, sseStatus: 'disconnected', error: null });
    };
    newEventSource.addEventListener('not_joined', notJoinedListener);

    const wordCloudListener = (event: MessageEvent) => {
      try {
        const wordCloud = JSON.parse(event.data) as WordCloudSnapshot;
        setSessionState(prev => ({ ...prev, wordCloud }));
      } catch (e) {
        console.error("[SSE] Error parsing 'word_cloud_update' data:", e);
      }
    };
    newEventSource.addEventListener('word_cloud_update', wordCloudListener);

    // Game Show (contract §1.6). Results / closes only count for the current slide (they can
    // arrive after the next CURRENT_SLIDE); a reconnect re-send applies to the same state again.
    // AVATAR_RESET also comes in CLASSIC (presenter moderation).
    const gameEventListener = (event: MessageEvent) => {
      let gameEvent: GameEvent;
      try {
        gameEvent = JSON.parse(event.data) as GameEvent;
      } catch (e) {
        console.error("[SSE] Error parsing 'game_event' data:", e);
        return;
      }
      if (!gameEvent || typeof gameEvent !== 'object' || typeof gameEvent.type !== 'string') return;
      if (gameEvent.type === 'AVATAR_RESET' && typeof gameEvent.avatar === 'string') {
        storeSessionAvatar(inviteCode, username, gameEvent.avatar);
        if (!isGameShowRef.current) {
          toast.info("Your host changed your avatar", { description: "You have a new avatar for this session." });
        }
      }
      const receivedAt = Date.now();
      setSessionState(prev => applyGameEvent(prev, gameEvent, receivedAt));
    };
    newEventSource.addEventListener('game_event', gameEventListener);

    const updateSlidesListener = async () => {
      const synced = await syncSessionState();
      if (synced === 'failed') {
        toast.error("Update Failed", { description: "Could not retrieve the latest presentation changes." });
      }
    };
    newEventSource.addEventListener('update_slides', updateSlidesListener);
  // session_status intentionally excluded — it caused a reconnection loop on every status change.
  // sessionIdRef is used instead of sessionState.sessionId to avoid that dep as well.
  }, [username, inviteCode, authQuery, updateSessionState, sendClientHeartbeat, syncSessionState, markEnded, stopConnection]);

  connectSseRef.current = connectSse;

  useEffect(() => {
    mountedRef.current = true;
    connectSse();

    /** Reconnect straight away (user came back or the network returned), then catch up. */
    const reconnectNow = () => {
      if (stoppedRef.current || isReconnectingFromVisibilityRef.current) return;
      isReconnectingFromVisibilityRef.current = true;
      reconnectAttemptsRef.current = 0;
      if (reconnectTimerRef.current) {
        clearTimeout(reconnectTimerRef.current);
        reconnectTimerRef.current = null;
      }
      connectSse();
      syncSessionState().finally(() => {
        isReconnectingFromVisibilityRef.current = false;
      });
    };

    const isStreamDown = () => {
      const es = eventSourceRef.current;
      return !es || es.readyState === EventSource.CLOSED;
    };

    // ----- Visibility Change Handler -----
    // When the user returns to the tab after a phone call, app switch, or
    // screen lock, reconnect the SSE stream if it is down and sync state.
    const handleVisibilityChange = () => {
      if (document.hidden) {
        tabHiddenAtRef.current = Date.now();
        return;
      }
      const hiddenDuration = tabHiddenAtRef.current ? Date.now() - tabHiddenAtRef.current : 0;
      tabHiddenAtRef.current = null;
      if (stoppedRef.current) return;

      // Reconnect whenever the stream is down, however short the absence was (L11)
      if (isStreamDown()) {
        reconnectNow();
      } else if (hiddenDuration >= MIN_HIDDEN_DURATION_FOR_SYNC_MS) {
        // Connection is still open — send a heartbeat and sync in case we missed events
        sendClientHeartbeat();
        syncSessionState();
      }
    };

    // Also handle network reconnection (e.g., WiFi/cellular switches)
    const handleOnline = () => {
      if (stoppedRef.current) return;
      if (isStreamDown()) reconnectNow();
    };

    document.addEventListener('visibilitychange', handleVisibilityChange);
    window.addEventListener('online', handleOnline);

    return () => {
      mountedRef.current = false;
      document.removeEventListener('visibilitychange', handleVisibilityChange);
      window.removeEventListener('online', handleOnline);
      stopConnection();
      reconnectAttemptsRef.current = 0;
      isReconnectingFromVisibilityRef.current = false;
    };
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [connectSse]);

  return sessionState;
};

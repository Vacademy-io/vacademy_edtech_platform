/**
 * Live-session state machine for the presenter:
 *   checking → waiting → live → finished      (plus lost / error)
 *
 * Reimplements the session half of SlideEditorComponent.tsx (create 530-548,
 * start 558-575, finish 733-760) and the SSE + optimistic move of
 * ActualPresentationDisplay.tsx (119-240, 285-337) without the editor, router,
 * audio, transcript or recommendation code.
 *
 * Creation happens before this hook mounts (activeSession.createLiveSession),
 * so a remount — error-boundary retry, Home and back, app restart — resumes the
 * stored session instead of creating a second one.
 *
 * Game Show sessions (game_mode GAME_SHOW) also collect, for the stage: timing facts
 * (answer_open_at / game_phase) from the resume read, the stream, start and move; the
 * answered count; one server clock per session; the live theme. `game` is null for a
 * Classic session, whose behaviour is unchanged.
 */
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { toast } from 'sonner';
import { useTranslation } from 'react-i18next';
import {
    classicRankingSeconds,
    leaderboardAutoSeconds,
    LEGACY_LEADERBOARD_AUTO_SECONDS,
    ServerClock,
} from '@/components/common/slides/game-show/gameShowModel';
import type { GameAnswerCount } from '@/components/common/slides/game-show/types';
import {
    cacheSession,
    clearActiveSession,
    endSession,
    getCachedSession,
    noteRefusedSession,
    readActiveSession,
    updateActiveSession,
    restorePresenterKey,
    type ActiveVoltSession,
} from './activeSession';
import {
    gameFactFromSession,
    gameFactFromState,
    openPresenterSse,
    type PanelGameFact,
    type PresenterSseConnection,
    type PresenterSseStatus,
} from './presenterSse';
import { navigate } from '../router';
import {
    forgetPresenterKey,
    getUpdatedDetails,
    isPresenterKeyRefused,
    isServerRejection,
    moveSession,
    startSession,
    voltErrorMessage,
} from './voltApi';
import type { VoltLiveSession, VoltParticipant } from './types';

export type VoltLivePhase = 'checking' | 'waiting' | 'live' | 'finished' | 'lost' | 'error';

/** Game Show state for the lobby and the stage. */
export interface PanelVoltGame {
    themeId: string | null;
    /** The theme was switched live (POST /game/theme succeeded). */
    setThemeId: (themeId: string) => void;
    /** Recent timing facts, oldest first (the stage picks the ones about its slide). */
    facts: PanelGameFact[];
    answerCount: GameAnswerCount | null;
    /** Server clock (epoch ms). */
    serverNow: () => number;
    scoreboardEachQuestion: boolean;
    /** Seconds the answer reveal stays before the leaderboard comes up by itself. */
    autoLeaderboardSeconds: number;
    /** false = "Leaderboard at the end: Do not show": the game ends with a wrap-up, no podium. */
    ranksShared: boolean;
}

/** Enough to cover a resume read + stream state + a few quick moves. */
const MAX_GAME_FACTS = 8;

export interface PanelVoltSession {
    phase: VoltLivePhase;
    record: ActiveVoltSession | null;
    session: VoltLiveSession | null;
    participants: VoltParticipant[];
    sseStatus: PresenterSseStatus;
    slideIndex: number;
    slideStartTimestamp: number | null;
    errorDetail?: string;
    start: (firstSlideOrder: number) => Promise<void>;
    /** Optimistic: shows `index` at once, then tells the server (serialised, latest wins). */
    move: (index: number, slideOrder: number) => void;
    /** Finish on the server. Rethrows on a network failure (record kept). */
    end: () => Promise<void>;
    retry: () => void;
    reconnect: () => void;
    /** Null for a Classic session. */
    game: PanelVoltGame | null;
    /** Classic: seconds after time's up before the overall ranking opens; null = not on. */
    classicRankingSeconds: number | null;
}

export function usePanelVoltSession(sessionId: string | undefined): PanelVoltSession {
    const { t } = useTranslation('volt');
    const [phase, setPhase] = useState<VoltLivePhase>('checking');
    const [record, setRecord] = useState<ActiveVoltSession | null>(null);
    const [session, setSession] = useState<VoltLiveSession | null>(null);
    const [participants, setParticipants] = useState<VoltParticipant[]>([]);
    const [sseStatus, setSseStatus] = useState<PresenterSseStatus>('connecting');
    const [slideIndex, setSlideIndex] = useState(0);
    const [slideStartTimestamp, setSlideStartTimestamp] = useState<number | null>(null);
    const [errorDetail, setErrorDetail] = useState<string | undefined>();
    const [attempt, setAttempt] = useState(0);
    const sseRef = useRef<PresenterSseConnection | null>(null);
    // Game Show only (all stay empty for a Classic session).
    const [gameFacts, setGameFacts] = useState<PanelGameFact[]>([]);
    const [gameAnswerCount, setGameAnswerCount] = useState<GameAnswerCount | null>(null);
    const [gameThemeId, setGameThemeId] = useState<string | null>(null);
    const clockRef = useRef<{ sessionId: string | undefined; clock: ServerClock }>({
        sessionId,
        clock: new ServerClock(),
    });
    if (clockRef.current.sessionId !== sessionId) {
        clockRef.current = { sessionId, clock: new ServerClock() };
    }

    /** Samples the clock and keeps the fact (Game Show facts only; null is ignored). */
    const noteGameFact = useCallback((fact: PanelGameFact | null) => {
        if (!fact) return;
        clockRef.current.clock.sample(fact.serverTime, fact.receivedAt);
        setGameFacts((list) => [...list, fact].slice(-MAX_GAME_FACTS));
    }, []);

    /** The deck screen explains a refused key and offers the ways forward. */
    const leaveRefused = useCallback(() => {
        const refusal = sessionId ? noteRefusedSession(sessionId) : null;
        if (!refusal) {
            setPhase('lost');
            return;
        }
        setPhase('checking');
        navigate('volt', { view: 'deck', id: refusal.presentationId }, { replace: true });
    }, [sessionId]);

    // ---------------------------------------------------------------- resolve
    useEffect(() => {
        let cancelled = false;
        setPhase('checking');
        setErrorDetail(undefined);
        setGameFacts([]);
        setGameAnswerCount(null);
        const stored = readActiveSession();
        if (!sessionId || !stored || stored.sessionId !== sessionId) {
            setRecord(null);
            setPhase('lost');
            return undefined;
        }
        setRecord(stored);
        restorePresenterKey(stored);

        // Straight after create the in-memory DTO is fresh; once live, the server's
        // copy (current slide, slide timer) is the truth, so re-read it.
        const cached = getCachedSession(sessionId);
        if (cached && stored.status === 'waiting') {
            setSession(cached);
            setGameThemeId(cached.theme_id ?? null);
            setSlideIndex(0);
            setSlideStartTimestamp(null);
            setPhase('waiting');
            return undefined;
        }

        getUpdatedDetails(sessionId)
            .then((server) => {
                if (cancelled) return;
                const receivedAt = Date.now();
                // An ended session comes back as 200 {session_status: FINISHED} with no
                // slides: nothing left to resume, same as the server refusing it.
                const status = String(server.session_status || '').toUpperCase();
                if (status === 'FINISHED' || status === 'ENDED' || status === 'CANCELLED') {
                    clearActiveSession(sessionId);
                    forgetPresenterKey();
                    setPhase('lost');
                    return;
                }
                cacheSession(server);
                setSession(server);
                if (server.game_mode === 'GAME_SHOW') {
                    setGameThemeId(server.theme_id ?? null);
                    // The receive time, never the round-trip midpoint: ServerClock keeps the
                    // largest offset it sees, so a sample may only undershoot (by the delay).
                    noteGameFact(gameFactFromSession(server, receivedAt));
                }
                const live = server.session_status === 'LIVE';
                // The server's index is where learners are; prefer it to the stored one.
                const index =
                    typeof server.current_slide_index === 'number'
                        ? server.current_slide_index
                        : stored.slideIndex;
                setSlideIndex(index);
                setSlideStartTimestamp(server.slide_start_timestamp ?? null);
                updateActiveSession(sessionId, {
                    status: live ? 'live' : 'waiting',
                    slideIndex: index,
                });
                setPhase(live ? 'live' : 'waiting');
            })
            .catch((error: unknown) => {
                if (cancelled) return;
                if (isServerRejection(error)) {
                    // Unknown or FINISHED on the server: nothing left to resume.
                    clearActiveSession(sessionId);
                    forgetPresenterKey();
                    setPhase('lost');
                } else {
                    setErrorDetail(voltErrorMessage(error));
                    setPhase('error');
                }
            });
        return () => {
            cancelled = true;
        };
    }, [sessionId, attempt, noteGameFact]);

    // -------------------------------------------------------------------- SSE
    const sseWanted = phase === 'waiting' || phase === 'live';
    useEffect(() => {
        if (!sessionId || !sseWanted) return undefined;
        const connection = openPresenterSse(sessionId, {
            onParticipants: (list) => setParticipants(list),
            onStatus: setSseStatus,
            onRefused: leaveRefused,
            onState: (state) => {
                if (state.sessionStatus === 'FINISHED') {
                    clearActiveSession(sessionId);
                    setPhase('finished');
                }
                // Only Game Show sessions send the game keys.
                noteGameFact(gameFactFromState(state));
            },
            onGameAnswerCount: (count) => setGameAnswerCount(count),
        });
        sseRef.current = connection;
        setSseStatus(connection.getStatus());
        return () => {
            connection.close();
            if (sseRef.current === connection) sseRef.current = null;
        };
    }, [sessionId, sseWanted, leaveRefused, noteGameFact]);

    // ------------------------------------------------------------------ start
    const start = useCallback(
        async (firstSlideOrder: number) => {
            if (!sessionId) return;
            try {
                const result = await startSession(sessionId, firstSlideOrder);
                noteGameFact(gameFactFromSession(result));
                setSlideIndex(0);
                setSlideStartTimestamp(result?.slide_start_timestamp ?? Date.now());
                updateActiveSession(sessionId, { status: 'live', slideIndex: 0 });
                setPhase('live');
            } catch (error) {
                if (isPresenterKeyRefused(error)) {
                    leaveRefused();
                    return;
                }
                toast.error(t('live.startFailed'), { description: voltErrorMessage(error) });
            }
        },
        [sessionId, t, leaveRefused, noteGameFact]
    );

    // ------------------------------------------------------------------- move
    const wantedRef = useRef<{ index: number; order: number } | null>(null);
    const sentRef = useRef<number | null>(null);
    const inFlightRef = useRef(false);

    const pump = useCallback(async () => {
        if (!sessionId || inFlightRef.current) return;
        inFlightRef.current = true;
        try {
            while (wantedRef.current && wantedRef.current.index !== sentRef.current) {
                const target = wantedRef.current;
                try {
                    const result = await moveSession(sessionId, target.order);
                    sentRef.current = target.index;
                    if (
                        wantedRef.current?.index === target.index &&
                        result?.slide_start_timestamp
                    ) {
                        setSlideStartTimestamp(result.slide_start_timestamp);
                    }
                    // A reply for a slide the teacher has already left is not timing.
                    if (wantedRef.current?.index === target.index) {
                        noteGameFact(gameFactFromSession(result));
                    }
                } catch (error) {
                    if (isPresenterKeyRefused(error)) {
                        leaveRefused();
                        break;
                    }
                    // One toast per failed sync (ActualPresentationDisplay.tsx:306), then stop.
                    toast.error(t('live.moveFailed'), { description: voltErrorMessage(error) });
                    sentRef.current = null;
                    break;
                }
            }
        } finally {
            inFlightRef.current = false;
        }
    }, [sessionId, t, leaveRefused, noteGameFact]);

    const move = useCallback(
        (index: number, slideOrder: number) => {
            setSlideIndex(index);
            if (!sessionId) return;
            setSlideStartTimestamp(Date.now());
            updateActiveSession(sessionId, { slideIndex: index });
            wantedRef.current = { index, order: slideOrder };
            void pump();
        },
        [sessionId, pump]
    );

    // -------------------------------------------------------------------- end
    const end = useCallback(async () => {
        if (!sessionId) return;
        try {
            await endSession(sessionId);
        } catch (error) {
            if (!isPresenterKeyRefused(error)) throw error;
            leaveRefused();
            return;
        }
        sseRef.current?.close();
        setPhase('finished');
    }, [sessionId, leaveRefused]);

    const retry = useCallback(() => setAttempt((value) => value + 1), []);
    const reconnect = useCallback(() => sseRef.current?.reconnect(), []);

    // ------------------------------------------------------------- game show
    const serverNow = useCallback(() => clockRef.current.clock.now(), []);
    const setThemeId = useCallback(
        (themeId: string) => {
            setGameThemeId(themeId);
            // A remount in the lobby reads the cached create DTO: keep its theme current.
            const cached = sessionId ? getCachedSession(sessionId) : undefined;
            if (cached) cacheSession({ ...cached, theme_id: themeId });
        },
        [sessionId]
    );
    const isGameShow = session?.game_mode === 'GAME_SHOW' || record?.gameMode === 'GAME_SHOW';
    const scoreboardEachQuestion =
        session?.scoreboard_each_question ?? record?.scoreboardEachQuestion ?? true;
    const ranksShared = (session?.show_results_at_last_slide ?? record?.showLeaderboard) !== false;
    const autoSeconds = leaderboardAutoSeconds(
        session?.leaderboard_auto_seconds ?? record?.leaderboardAutoSeconds
    );
    const autoLeaderboardSeconds = autoSeconds ?? LEGACY_LEADERBOARD_AUTO_SECONDS;
    const classicRanking = isGameShow
        ? null
        : classicRankingSeconds({
              scoreboard_each_question:
                  session?.scoreboard_each_question ?? record?.scoreboardEachQuestion,
              leaderboard_auto_seconds: autoSeconds,
              show_results_at_last_slide: session?.show_results_at_last_slide ?? record?.showLeaderboard,
              default_seconds_for_question:
                  session?.default_seconds_for_question ?? record?.defaultSecondsForQuestion,
          });
    const game = useMemo<PanelVoltGame | null>(
        () =>
            isGameShow
                ? {
                      themeId: gameThemeId ?? session?.theme_id ?? null,
                      setThemeId,
                      facts: gameFacts,
                      answerCount: gameAnswerCount,
                      serverNow,
                      scoreboardEachQuestion,
                      autoLeaderboardSeconds,
                      ranksShared,
                  }
                : null,
        [
            isGameShow,
            gameThemeId,
            session?.theme_id,
            setThemeId,
            gameFacts,
            gameAnswerCount,
            serverNow,
            scoreboardEachQuestion,
            autoLeaderboardSeconds,
            ranksShared,
        ]
    );

    return {
        phase,
        record,
        session,
        participants,
        sseStatus,
        slideIndex,
        slideStartTimestamp,
        errorDetail,
        start,
        move,
        end,
        retry,
        reconnect,
        game,
        classicRankingSeconds: classicRanking,
    };
}

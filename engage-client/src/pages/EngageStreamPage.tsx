// src/pages/EngageStreamPage.tsx
import React, { useEffect, useState } from 'react';
import { useParams, useLocation, Navigate } from 'react-router-dom';
import { useEngageSession } from '@/hooks/useEngageSession';
import { SessionController } from '@/components/SessionController';
import { LoadingSpinner } from '@/components/LoadingSpinner';
import { ErrorMessage } from '@/components/errorMessage';
import { type SessionDetailsResponse } from '@/types';
import { fetchUpdatedDetails, getStoredParticipantToken, mergeSessionDetails } from '@/services/engageApi';

const SESSION_STORAGE_KEY = 'engage_session_data';
// The join response is live state only for a few seconds; after that (e.g. a refresh) we re-fetch
const FRESH_JOIN_WINDOW_MS = 15000;

interface PersistedSessionData {
  username: string;
  inviteCode: string;
  participantToken?: string | null;
  initialSessionData: SessionDetailsResponse;
  savedAt: number;
}

interface EngageNavState {
  username?: string;
  initialSessionData?: SessionDetailsResponse;
  participantToken?: string | null;
  clockOffsetMs?: number;
  joinedAt?: number;
}

type PreparedSession =
  | { status: 'loading' }
  | { status: 'redirect'; to: string }
  | {
      status: 'ready';
      username: string;
      participantToken: string | null;
      sessionData: SessionDetailsResponse;
      clockOffsetMs: number;
    };

/**
 * Persist critical session data to sessionStorage so it survives
 * page reloads caused by mobile browsers suspending and resuming tabs.
 */
function persistSessionData(data: PersistedSessionData) {
  try {
    sessionStorage.setItem(SESSION_STORAGE_KEY, JSON.stringify(data));
  } catch (e) {
    console.error('[EngageStreamPage] Failed to persist session data:', e);
  }
}

/**
 * Recover session data from sessionStorage.
 * Returns null if no data, data is expired (>3 hours), or inviteCode doesn't match.
 */
function recoverSessionData(inviteCode: string): PersistedSessionData | null {
  try {
    const raw = sessionStorage.getItem(SESSION_STORAGE_KEY);
    if (!raw) return null;
    const parsed: PersistedSessionData = JSON.parse(raw);
    // Validate the data matches the current session
    if (parsed.inviteCode !== inviteCode) return null;
    // Expire after 3 hours
    if (Date.now() - parsed.savedAt > 3 * 60 * 60 * 1000) {
      sessionStorage.removeItem(SESSION_STORAGE_KEY);
      return null;
    }
    return parsed;
  } catch (e) {
    console.error('[EngageStreamPage] Failed to recover session data:', e);
    return null;
  }
}

export const EngageStreamPage: React.FC = () => {
  const { inviteCode } = useParams<{ inviteCode: string }>();
  const location = useLocation();
  const navState = location.state as EngageNavState | null;
  const [prepared, setPrepared] = useState<PreparedSession>({ status: 'loading' });

  useEffect(() => {
    let cancelled = false;

    const prepare = async () => {
      if (!inviteCode) {
        setPrepared({ status: 'redirect', to: '/' });
        return;
      }

      // Primary source: navigation state (from JoinPage). Fallback: sessionStorage (mobile reloads).
      let stored: PersistedSessionData | null = null;
      let joinClockOffsetMs = 0;
      let freshFromJoin = false;
      if (navState?.username && navState.initialSessionData) {
        stored = {
          username: navState.username,
          inviteCode,
          participantToken: navState.participantToken ?? navState.initialSessionData.participant_token ?? null,
          initialSessionData: navState.initialSessionData,
          savedAt: Date.now(),
        };
        persistSessionData(stored);
        joinClockOffsetMs = navState.clockOffsetMs ?? 0;
        freshFromJoin = typeof navState.joinedAt === 'number' && Date.now() - navState.joinedAt < FRESH_JOIN_WINDOW_MS;
      } else {
        stored = recoverSessionData(inviteCode);
      }

      if (!stored) {
        setPrepared({ status: 'redirect', to: '/' });
        return;
      }
      if ((stored.initialSessionData.invite_code || '').toUpperCase() !== inviteCode.toUpperCase()) {
        setPrepared({ status: 'redirect', to: `/?error=session_mismatch&code=${inviteCode}` });
        return;
      }

      const participantToken = stored.participantToken || getStoredParticipantToken(inviteCode, stored.username) || null;
      const base = stored.initialSessionData;

      if (freshFromJoin) {
        setPrepared({ status: 'ready', username: stored.username, participantToken, sessionData: base, clockOffsetMs: joinClockOffsetMs });
        return;
      }

      // After a refresh the stored snapshot is old: live state (slide, timer, status) comes from the server
      const result = await fetchUpdatedDetails(base.session_id);
      if (cancelled) return;

      let sessionData: SessionDetailsResponse;
      let clockOffsetMs = joinClockOffsetMs;
      if (result.kind === 'ok') {
        sessionData = mergeSessionDetails(base, result.data);
        clockOffsetMs = result.clockOffsetMs || clockOffsetMs;
      } else if (result.kind === 'ended') {
        const merged = mergeSessionDetails(base, result.data);
        sessionData = { ...merged, session_status: result.data?.session_status ?? 'ENDED' };
      } else {
        // Couldn't reach the server: show the snapshot without its stale timer; the first live event corrects it
        sessionData = { ...base, slide_start_timestamp: null };
      }
      setPrepared({ status: 'ready', username: stored.username, participantToken, sessionData, clockOffsetMs });
    };

    prepare();
    return () => {
      cancelled = true;
    };
  }, [inviteCode, navState]);

  if (prepared.status === 'redirect') {
    return <Navigate to={prepared.to} replace />;
  }

  if (prepared.status === 'loading' || !inviteCode) {
    return <LoadingSpinner fullScreen text="Preparing your session..." />;
  }

  return (
    <EngageSessionView
      key={prepared.sessionData.session_id}
      inviteCode={inviteCode}
      username={prepared.username}
      participantToken={prepared.participantToken}
      initialSessionData={prepared.sessionData}
      initialClockOffsetMs={prepared.clockOffsetMs}
    />
  );
};

interface EngageSessionViewProps {
  inviteCode: string;
  username: string;
  participantToken: string | null;
  initialSessionData: SessionDetailsResponse;
  initialClockOffsetMs: number;
}

const EngageSessionView: React.FC<EngageSessionViewProps> = (props) => {
  const sessionState = useEngageSession(props);

  if (sessionState.sseStatus === 'error' && !sessionState.sessionData) {
    return (
      <div className="flex items-center justify-center min-h-screen bg-gradient-to-br from-slate-900 via-slate-800 to-slate-900 relative overflow-hidden p-4">
        {/* Floating background orbs */}
        <div className="absolute inset-0 bg-gradient-to-r from-blue-900/10 via-transparent to-purple-900/10 pointer-events-none" />
        <div className="floating-orb top-1/4 left-1/4 w-96 h-96 bg-blue-500/5" />
        <div className="floating-orb bottom-1/4 right-1/4 w-96 h-96 bg-purple-500/5" style={{ animationDelay: '2s' }} />

        <div className="relative z-10">
          <ErrorMessage title="Initialization Error" message={sessionState.error || "Could not initialize the session."} className="max-w-lg"/>
        </div>
      </div>
    );
  }

  return <SessionController sessionState={sessionState} />;
};

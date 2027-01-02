// src/pages/JoinPage.tsx
import React, { useCallback, useEffect, useState } from 'react';
import { useNavigate, useLocation } from 'react-router-dom';
import { JoinSessionForm, type JoinAvatarChoice } from '@/components/JoinSessionForm';
import { computeClockOffset, fetchSessionLook, getSessionDetails, getStoredParticipantToken, storeParticipantToken } from '@/services/engageApi';
import { getSessionAvatar, isBuiltInAvatarId, isGameShowSession, isPhotoAvatarId, storeSessionAvatar } from '@/lib/gameShow';
import { GameBackground, GameSoundEngine, ensureGameThemeFonts, resolveGameTheme, usePrefersReducedMotion } from '@/game-theme';
import { toast } from "sonner";
import { Tv2 } from 'lucide-react';


export const JoinPage: React.FC = () => {
  const navigate = useNavigate();
  const location = useLocation();
  const [isJoining, setIsJoining] = useState(false);

  const initialInviteCode = location.state?.inviteCode as string | undefined;

  // Game Show sessions: the join page wears the session's theme (looked up from the typed code)
  const [typedCode, setTypedCode] = useState((initialInviteCode || '').trim().toUpperCase());
  const [themeId, setThemeId] = useState<string | null>(null);
  const onInviteCodeChange = useCallback((code: string) => setTypedCode(code), []);
  useEffect(() => {
    if (typedCode.length < 4) {
      setThemeId(null);
      return undefined;
    }
    let cancelled = false;
    const timer = window.setTimeout(() => {
      fetchSessionLook(typedCode).then((look) => {
        if (!cancelled) setThemeId(look.gameShow ? resolveGameTheme(look.themeId).id : null);
      });
    }, initialInviteCode && typedCode === initialInviteCode.trim().toUpperCase() ? 0 : 450);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [typedCode, initialInviteCode]);

  const handleJoinSession = async (inviteCode: string, rawUsername: string, avatarChoice?: JoinAvatarChoice) => {
    const username = rawUsername.trim();
    setIsJoining(true);
    try {
      // A token stored from an earlier join lets the server treat this as a rejoin by the same person
      const storedToken = getStoredParticipantToken(inviteCode, username);
      // Game Show avatar (harmless in CLASSIC). The avatar (or photo) from an earlier join of this session
      // is kept unless the learner picked a new one on the form (the server keeps the old one when none is sent).
      const previousAvatar = getSessionAvatar(inviteCode, username);
      const avatar = avatarChoice && isBuiltInAvatarId(avatarChoice.avatar) && (avatarChoice.chosen || !previousAvatar)
        ? avatarChoice.avatar
        : undefined;
      const sessionData = await getSessionDetails(inviteCode, {
        username,
        status: 'INIT',
        ...(storedToken ? { participant_token: storedToken } : {}),
        ...(avatar ? { avatar } : {}),
      });
      const clockOffsetMs = computeClockOffset(sessionData.server_time);
      const participantToken = sessionData.participant_token || storedToken || null;
      if (participantToken) storeParticipantToken(inviteCode, username, participantToken);
      // The server returns the avatar it kept (e.g. a photo uploaded on another device); prefer it.
      const serverAvatar = (sessionData as { avatar?: unknown }).avatar;
      if (typeof serverAvatar === 'string' && (isBuiltInAvatarId(serverAvatar) || isPhotoAvatarId(serverAvatar))) {
        storeSessionAvatar(inviteCode, username, serverAvatar);
      } else if (avatar) {
        storeSessionAvatar(inviteCode, username, avatar);
      }
      if (isGameShowSession(sessionData) && sessionData.phone_sounds === true) {
        // Phone sounds are on for this game: unlock audio while the Join tap still counts as a gesture
        // (browsers that need a fresh tap get it from the game screen's first tap / sound button)
        const engine = GameSoundEngine.get();
        engine.configure({ device: 'phone' });
        void engine.unlock();
      }
      toast.success("Successfully joined!", {
        description: `Welcome, ${username}! Waiting for session to start.`,
      });
      navigate(`/engage/${inviteCode}`, {
        state: { username, initialSessionData: sessionData, participantToken, clockOffsetMs, joinedAt: Date.now() },
      });
    } catch (error: any) {
      toast.error("Join Failed", {
        description: error.message || "Could not join the session. Please check the code and try again.",
      });
      throw error; // rethrow to be caught by form
    } finally {
      setIsJoining(false);
    }
  };

  const theme = themeId ? resolveGameTheme(themeId) : null;
  const prefersReduced = usePrefersReducedMotion();
  useEffect(() => {
    if (theme) ensureGameThemeFonts(theme.id);
  }, [theme]);

  // One tree for both looks, so the form (and what was typed) survives the theme arriving
  const rootClass = theme
    ? ['gt-root', 'gs-join-themed', theme.reducedMotionByDefault || prefersReduced ? 'gt-reduced-motion' : ''].filter(Boolean).join(' ')
    : 'flex flex-col items-center justify-center min-h-screen bg-gradient-to-br from-slate-900 via-slate-800 to-slate-900 relative overflow-hidden p-4';

  return (
    <div
      className={rootClass}
      data-game-theme={theme ? theme.id : undefined}
      data-game-dark={theme ? (theme.dark ? 'true' : 'false') : undefined}
    >
      {theme ? (
        <GameBackground themeId={theme.id} variant="phone" />
      ) : (
        <>
          {/* Floating background orbs */}
          <div className="absolute inset-0 bg-gradient-to-r from-blue-900/10 via-transparent to-purple-900/10 pointer-events-none" />
          <div className="floating-orb top-1/4 left-1/4 w-96 h-96 bg-blue-500/5" />
          <div className="floating-orb bottom-1/4 right-1/4 w-96 h-96 bg-purple-500/5" style={{ animationDelay: '2s' }} />
        </>
      )}

      {/* Main content */}
      <div className={theme ? 'gs-join-inner' : 'relative z-10 flex flex-col items-center'}>
        {theme ? (
          <div className="gs-join-hero">
            <span className="gt-chip is-accent gs-join-chip">{theme.copy.lobbyTitle}</span>
            <h1 className="gt-heading gs-join-heading">Live session</h1>
          </div>
        ) : (
          <div className="mb-8 flex items-center">
            <Tv2 size={40} className="text-orange-400 mr-3" />
            <h1 className="text-4xl font-bold tracking-tight text-white">
              Engage Platform
            </h1>
          </div>
        )}

        <JoinSessionForm
          onJoin={handleJoinSession}
          isJoining={isJoining}
          initialInviteCode={initialInviteCode}
          themeId={theme ? theme.id : null}
          onInviteCodeChange={onInviteCodeChange}
        />

        <footer className={theme ? 'gs-join-footer' : 'mt-12 text-center'}>
          <p className={theme ? 'gs-join-footnote' : 'text-white/60 text-xs font-medium'}>&copy; {new Date().getFullYear()} Vacademy. All rights reserved.</p>
          {theme ? null : <p className="text-orange-300 font-medium mt-1">Ready to engage and learn!</p>}
        </footer>
      </div>
    </div>
  );
};
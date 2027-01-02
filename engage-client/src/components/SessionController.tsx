// src/components/SessionController.tsx
import React from 'react';
import { type UserSession, isSessionEnded } from '@/types';
import { LoadingSpinner } from './LoadingSpinner';
import { ErrorMessage } from './errorMessage';
import { WaitingScreen } from './WaitingScreen';
import { SlideRenderer } from './SlideRenderer';
import { SessionEndedScreen } from './SessionEndedScreen';
import { ParticipantLeaderboard } from './ParticipantLeaderboard';
import { SessionHeader } from './SessionHeader';
import { MonitorSmartphone, WifiOff } from 'lucide-react';
import { GameShowController } from './game/GameShowController';
import { isGameShowSession } from '@/lib/gameShow';

interface SessionControllerProps {
  sessionState: UserSession;
}

export const SessionController: React.FC<SessionControllerProps> = ({ sessionState }) => {
  // Another tab or device took over this name: don't fight over the stream, offer to come back here
  if (sessionState.sessionReplaced) {
    return (
      <div className="min-h-screen bg-gradient-to-br from-slate-900 via-slate-800 to-slate-900 relative overflow-hidden">
        <div className="absolute inset-0 bg-gradient-to-r from-blue-900/10 via-transparent to-purple-900/10 pointer-events-none" />
        <div className="flex flex-col items-center justify-center min-h-screen relative z-10 p-6 gap-5 text-center">
          <div className="flex items-center justify-center w-16 h-16 bg-amber-400/20 border border-amber-300/30 rounded-full backdrop-blur-sm">
            <MonitorSmartphone className="size-8 text-amber-300" />
          </div>
          <h2 className="text-xl font-semibold text-white max-w-md">You opened this session in another tab or device</h2>
          <p className="text-white/70 text-sm max-w-md">
            Only one window can take part at a time. Close this one, or continue here instead.
          </p>
          <button
            onClick={() => window.location.reload()}
            className="px-6 py-3 rounded-xl bg-gradient-to-r from-orange-500 to-amber-600 hover:from-orange-600 hover:to-amber-700 text-white font-semibold shadow-lg shadow-orange-500/25 transition-all duration-300 ease-out backdrop-blur-sm"
          >
            Rejoin here
          </button>
        </div>
      </div>
    );
  }

  if (sessionState.notJoined) {
    return (
      <div className="min-h-screen bg-gradient-to-br from-slate-900 via-slate-800 to-slate-900 relative overflow-hidden">
        <div className="flex flex-col items-center justify-center min-h-screen relative z-10 p-6 gap-5 text-center">
          <h2 className="text-xl font-semibold text-white max-w-md">Please join the session again</h2>
          <p className="text-white/70 text-sm max-w-md">
            We couldn't confirm it's you in this session. Join again with your name.
          </p>
          <a
            href={`/${encodeURIComponent(sessionState.inviteCode)}`}
            className="px-6 py-3 rounded-xl bg-gradient-to-r from-orange-500 to-amber-600 hover:from-orange-600 hover:to-amber-700 text-white font-semibold shadow-lg shadow-orange-500/25 transition-all duration-300 ease-out"
          >
            Join again
          </a>
        </div>
      </div>
    );
  }

  const sessionEnded = isSessionEnded(sessionState.sessionData?.session_status);

  if (sessionState.sseStatus === 'connecting' && !sessionState.sessionData?.session_status) {
    return <LoadingSpinner fullScreen text="Initializing session..." />;
  }

  if (sessionState.error && sessionState.sseStatus === 'error' && !sessionEnded) {
     // If critical error, show full screen with a retry button
    return (
      <div className="min-h-screen bg-gradient-to-br from-slate-900 via-slate-800 to-slate-900 relative overflow-hidden">
        {/* Floating background orbs */}
        <div className="absolute inset-0 bg-gradient-to-r from-blue-900/10 via-transparent to-purple-900/10 pointer-events-none" />
        <div className="floating-orb top-1/4 left-1/4 w-96 h-96 bg-blue-500/5" />
        <div className="floating-orb bottom-1/4 right-1/4 w-96 h-96 bg-purple-500/5" style={{ animationDelay: '2s' }} />
        
        {sessionState.sessionData && <SessionHeader sessionState={sessionState} />}
        <div className="pt-16 flex flex-col items-center justify-center min-h-screen relative z-10 p-4 gap-4">
          <ErrorMessage title="Session Error" message={sessionState.error} className="max-w-lg" />
          <button
            onClick={() => window.location.reload()}
            className="px-6 py-3 rounded-xl bg-gradient-to-r from-orange-500 to-amber-600 hover:from-orange-600 hover:to-amber-700 text-white font-semibold shadow-lg shadow-orange-500/25 transition-all duration-300 ease-out hover:scale-105 backdrop-blur-sm"
          >
            Retry Connection
          </button>
        </div>
      </div>
    );
  }
  
  if (!sessionState.sessionData) {
     return <LoadingSpinner fullScreen text="Loading session data..." />;
  }

  // Game Show (opt-in per session): themed phone screens. CLASSIC continues below unchanged.
  if (isGameShowSession(sessionState.sessionData)) {
    return <GameShowController sessionState={sessionState} />;
  }

  // Render header for all active/waiting/ended states
  const MainContent = () => {
    switch (sessionState.sessionData!.session_status) {
      case 'INIT':
        return <WaitingScreen sessionTitle={sessionState.sessionData!.slides.title} />;
      
      case 'LIVE':
      case 'STARTED':
      case 'PAUSED': // Paused might need a specific screen, but for now shows current slide
        if (sessionState.currentSlide) {
          return <SlideRenderer currentSlide={sessionState.currentSlide} sessionState={sessionState} />;
        }
        return <LoadingSpinner text="Loading current slide..." className="pt-16" />; // pt-16 for header
        
      case 'FINISHED':
      case 'ENDED':
      case 'CANCELLED':
        // Show leaderboard if show_results_at_last_slide is enabled
        if (sessionState.sessionData!.show_results_at_last_slide && sessionState.sessionData!.session_status !== 'CANCELLED') {
          return (
            <ParticipantLeaderboard
              sessionId={sessionState.sessionId}
              username={sessionState.username}
              sessionTitle={sessionState.sessionData!.slides.title}
            />
          );
        }
        return <SessionEndedScreen sessionTitle={sessionState.sessionData!.slides.title} />;

      default:
        return (
          <div className="pt-16 flex items-center justify-center min-h-screen relative z-10 p-4"> {/* pt-16 for header */}
            <ErrorMessage title="Unknown Session State" message={`The session is in an unrecognized state: ${sessionState.sessionData!.session_status}.`} />
          </div>
        );
    }
  }

  return (
    <div className="flex flex-col min-h-screen bg-gradient-to-br from-slate-900 via-slate-800 to-slate-900 relative overflow-hidden">
      {/* Floating background orbs */}
      <div className="absolute inset-0 bg-gradient-to-r from-blue-900/10 via-transparent to-purple-900/10 pointer-events-none" />
      <div className="floating-orb top-1/4 left-1/4 w-96 h-96 bg-blue-500/5" />
      <div className="floating-orb bottom-1/4 right-1/4 w-96 h-96 bg-purple-500/5" style={{ animationDelay: '2s' }} />
      
      <SessionHeader sessionState={sessionState} />
      <main className="flex-grow pt-16 relative z-10"> {/* pt-16 to offset fixed header */}
        {!sessionEnded && (sessionState.sseStatus === 'reconnecting' || sessionState.sseStatus === 'disconnected') && (
          <div className="p-2 fixed top-16 left-0 right-0 z-50" role="status" aria-live="polite">
            <div className="max-w-4xl mx-auto">
              <div className="flex items-center justify-center gap-2 bg-amber-950/90 border border-amber-400/40 rounded-lg px-4 py-2 backdrop-blur-sm shadow-lg">
                <WifiOff className="size-4 shrink-0 text-amber-300" />
                <p className="text-amber-200 text-sm font-medium text-center">
                  {sessionState.error || 'Reconnecting to the live session...'}
                </p>
              </div>
            </div>
          </div>
        )}
        {/* Called as a function, not <MainContent />: a component defined inside render remounts on every
            state change, which wiped typed answers and the attempt count on each SSE update. */}
        {MainContent()}
      </main>
    </div>
  );
};
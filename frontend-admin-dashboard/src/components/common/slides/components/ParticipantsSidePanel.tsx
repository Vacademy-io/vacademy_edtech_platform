// components/ParticipantsSidePanel.tsx
import { isActiveParticipant, sortParticipantsActiveFirst } from '../utils/liveSession';
import React from 'react';
import { Button } from '@/components/ui/button';
import { CircleNotch, Users, WifiHigh, WifiSlash, X } from '@phosphor-icons/react';
import { ScrollArea } from '@/components/ui/scroll-area';
import { actionName } from '@/lib/action-names';
import { formatTime, formatDate } from '@/lib/formatters';
import { cn } from '@/lib/utils';
import { STAGE_ICON_BUTTON } from './stage';

// Participant interface should ideally be imported from a shared types file if used elsewhere,
// or defined in the parent component (ActualPresentationDisplay) that fetches the data.
// For this refactor, assuming ActualPresentationDisplay will pass typed participants.
interface Participant {
    username: string;
    user_id?: string | null;
    name?: string | null;
    email?: string | null;
    status: string;
    joined_at?: string; // ISO string
    last_active_at?: string; // ISO string, for INACTIVE participants
}

interface ParticipantsSidePanelProps {
    sessionId: string; // Still needed for context, potentially for actions within the panel
    isOpen: boolean;
    onClose: () => void;
    topOffset?: string;
    participants: Participant[]; // Received from parent
    sseStatus: 'connecting' | 'connected' | 'disconnected'; // Received from parent
}

// const ADMIN_SSE_URL_BASE_PARTICIPANTS = ...; // Removed, SSE logic is now in parent

// Helper to format date/time (can remain if not duplicated elsewhere)
const formatDateTime = (isoString?: string) => {
    if (!isoString) return 'N/A';
    try {
        const date = new Date(isoString);
        const today = new Date();
        if (
            date.getFullYear() === today.getFullYear() &&
            date.getMonth() === today.getMonth() &&
            date.getDate() === today.getDate()
        ) {
            return formatTime(date);
        }
        return formatDate(date, { year: undefined }) + ' ' + formatTime(date);
    } catch (e) {
        console.warn('Failed to format date:', isoString, e);
        return 'Invalid Date';
    }
};

export const ParticipantsSidePanel: React.FC<ParticipantsSidePanelProps> = ({
    sessionId, // Retained for now, might be removed if no participant-specific actions need it directly
    isOpen,
    onClose,
    topOffset = '0px',
    participants, // Now from props
    sseStatus, // Now from props
}) => {
    // Removed local state for participants and sseStatus
    // Removed eventSourceRef
    // Removed SSE connection useEffect

    if (!isOpen) return null;

    const connection =
        sseStatus === 'connected'
            ? { Mark: WifiHigh, label: 'Live', tone: 'text-success-300' }
            : sseStatus === 'connecting'
              ? { Mark: CircleNotch, label: 'Connecting', tone: 'animate-spin text-warning-300' }
              : { Mark: WifiSlash, label: 'Offline', tone: 'text-danger-300' };

    return (
        <div
            className="fixed end-0 top-0 z-[1000] flex h-screen w-80 flex-col border-s border-white/10 bg-neutral-900 text-white shadow-lg sm:w-96"
            style={{
                height: `calc(100vh - ${topOffset})`, // Adjusted to use topOffset correctly if header is outside
                top: topOffset, // Position panel below any fixed header
            }}
        >
            <div className="flex shrink-0 items-center justify-between gap-3 border-b border-white/10 px-4 py-3">
                <div>
                    <h3 className="text-subtitle font-semibold">
                        Participants
                        <span className="ms-2 font-normal tabular-nums text-white/70">
                            {sseStatus === 'connected'
                                ? participants.filter(isActiveParticipant).length
                                : '...'}
                        </span>
                    </h3>
                    <p className="mt-0.5 flex items-center gap-1.5 text-caption text-white/80">
                        <connection.Mark size={14} className={connection.tone} aria-hidden />
                        {connection.label}
                    </p>
                </div>
                <Button
                    title={actionName('close')}
                    variant="ghost"
                    size="icon"
                    onClick={onClose}
                    className={cn(STAGE_ICON_BUTTON, 'size-9')}
                >
                    <X size={18} />
                </Button>
            </div>

            <ScrollArea className="grow">
                {sseStatus === 'connecting' && participants.length === 0 && (
                    <div className="flex flex-col items-center px-6 py-12 text-center">
                        <CircleNotch size={24} className="mb-3 animate-spin text-white/70" />
                        <p className="text-body font-medium">Loading participants...</p>
                        <p className="mt-1 text-caption text-white/70">
                            Connecting to live session
                        </p>
                    </div>
                )}

                {sseStatus === 'disconnected' && participants.length === 0 && (
                    <div className="flex flex-col items-center px-6 py-12 text-center">
                        <WifiSlash size={24} className="mb-3 text-danger-300" aria-hidden />
                        <p className="text-body font-medium">Connection Lost</p>
                        <p className="mt-1 text-caption text-white/70">
                            Attempting to reconnect to participant updates...
                        </p>
                    </div>
                )}

                {sseStatus === 'connected' && participants.length === 0 && (
                    <div className="flex flex-col items-center px-6 py-12 text-center">
                        <Users size={24} className="mb-3 text-white/70" aria-hidden />
                        <p className="text-body font-medium">Waiting for participants</p>
                        <p className="mt-1 max-w-xs text-caption text-white/70">
                            Share the session code for participants to join this live session.
                        </p>
                    </div>
                )}

                {participants.length > 0 && (
                    <ul className="divide-y divide-white/10">
                        {sortParticipantsActiveFirst(participants).map((p, index) => {
                            const status = p.status?.toLowerCase();
                            const here = isActiveParticipant(p);
                            const seen =
                                (status === 'inactive' || status === 'inactive_disconnected') &&
                                p.last_active_at
                                    ? `Last active: ${formatDateTime(p.last_active_at)}`
                                    : status === 'active' && p.joined_at
                                      ? `Joined: ${formatDateTime(p.joined_at)}`
                                      : null;
                            return (
                                <li
                                    key={p.user_id || p.username + index}
                                    className={cn(
                                        'flex items-start gap-3 px-4 py-3',
                                        !here && 'text-white/70'
                                    )}
                                >
                                    <span
                                        className="flex size-8 shrink-0 items-center justify-center rounded-full bg-white/15 text-caption font-semibold"
                                        aria-hidden
                                    >
                                        {(p.name || p.username).charAt(0).toUpperCase()}
                                    </span>
                                    <span className="min-w-0 flex-1">
                                        <span
                                            className="block truncate text-body font-medium"
                                            title={p.username}
                                        >
                                            {p.name || p.username}
                                        </span>
                                        {p.email && (
                                            <span className="block truncate text-caption text-white/70">
                                                {p.email}
                                            </span>
                                        )}
                                        {seen && (
                                            <span className="block text-caption tabular-nums text-white/70">
                                                {seen}
                                            </span>
                                        )}
                                    </span>
                                    <span className="mt-0.5 flex shrink-0 items-center gap-1.5 text-caption">
                                        <span
                                            className={cn(
                                                'size-1.5 rounded-full',
                                                here ? 'bg-success-400' : 'bg-white/40'
                                            )}
                                            aria-hidden
                                        />
                                        {here ? 'Active' : 'Left'}
                                    </span>
                                </li>
                            );
                        })}
                    </ul>
                )}
            </ScrollArea>
        </div>
    );
};

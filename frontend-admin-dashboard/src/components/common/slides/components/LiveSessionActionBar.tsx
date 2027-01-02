// components/LiveSessionActionBar.tsx
import React, { useState, useEffect, useRef } from 'react'; // Added useEffect, useRef
import { Button } from '@/components/ui/button';
import {
    Users,
    X,
    PencilSimpleLine,
    Copy,
    CircleNotch,
    WifiHigh,
    WifiSlash,
    Microphone,
    PauseCircle,
    PlayCircle as PlayIcon,
    Download,
    Faders,
    ChatText,
    FileText,
    Lightbulb,
} from '@phosphor-icons/react';
import { toast } from 'sonner';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import QRCodeStyling from 'qr-code-styling'; // Import QRCodeStyling
import { cn } from '@/lib/utils';
import { STAGE_BUTTON, STAGE_BUTTON_ON, STAGE_ICON_BUTTON, STAGE_TOP } from './stage';
import { PRODUCT_NAME } from '@/config/branding';

// QR Code instance (similar to SessionWaitingRoom)
const qrCodeInstance = new QRCodeStyling({
    width: 140, // Slightly bigger size for better visibility
    height: 140,
    type: 'svg',
    dotsOptions: { color: '#1E293B', type: 'rounded' }, // Darker dots for better contrast
    backgroundOptions: { color: 'transparent' }, // Transparent background
    imageOptions: { crossOrigin: 'anonymous', margin: 4, imageSize: 0.2 },
    cornersSquareOptions: { type: 'extra-rounded', color: '#F97316' }, // Orange accents
    cornersDotOptions: { type: 'dot', color: '#EA580C' },
});

interface LiveSessionActionBarProps {
    inviteCode: string;
    currentSlideIndex: number;
    totalSlides: number;
    /** Active participants (people who left are not counted). */
    participantsCount: number;
    /** Participants who left; shown beside the count. */
    leftParticipantsCount?: number;
    onToggleParticipantsView: () => void;
    isParticipantsPanelOpen: boolean;
    onToggleWhiteboard: () => void;
    onGenerateTranscript?: () => void; // Add this line
    isTranscribing?: boolean; // Add this
    hasTranscript?: boolean; // Add this
    isWhiteboardOpen: boolean;
    /** sendResults: also email each participant their results (no AI summary needed). */
    onEndSession: (options?: { sendResults?: boolean }) => void;
    isEndingSession?: boolean;
    /** Bump to open the end-session confirm from elsewhere (e.g. the Game Show podium). */
    endConfirmRequest?: number;
    /** A real live session (not a preview): End asks for confirmation. */
    isLiveSession?: boolean;
    sseStatus?: 'connecting' | 'connected' | 'disconnected';
    // Audio Recording Props
    isAudioRecording?: boolean;
    isAudioPaused?: boolean;
    onPauseAudio?: () => void;
    onResumeAudio?: () => void;
    audioBlobUrl?: string | null; // Still needed for download link
    onDownloadAudio?: (format?: 'webm' | 'mp3') => void; // Modified to accept format
    recordingDuration?: number; // New prop
    // Recommendations Props
    onToggleRecommendations?: () => void;
    isRecommendationsPanelOpen?: boolean;
    recommendationsCount?: number;
}

// Helper to format seconds into MM:SS
const formatDuration = (totalSeconds: number = 0) => {
    const minutes = Math.floor(totalSeconds / 60);
    const seconds = totalSeconds % 60;
    return `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`;
};

export const LiveSessionActionBar: React.FC<LiveSessionActionBarProps> = ({
    inviteCode,
    currentSlideIndex,
    totalSlides,
    participantsCount,
    leftParticipantsCount = 0,
    onToggleParticipantsView,
    isParticipantsPanelOpen,
    onToggleWhiteboard,
    isWhiteboardOpen,
    onEndSession,
    isEndingSession,
    endConfirmRequest,
    isLiveSession = false,
    sseStatus,
    onGenerateTranscript,
    isTranscribing,
    hasTranscript,
    isAudioRecording,
    isAudioPaused,
    onPauseAudio,
    onResumeAudio,
    audioBlobUrl, // Keep for download
    onDownloadAudio, // New prop
    recordingDuration,
    onToggleRecommendations,
    isRecommendationsPanelOpen,
    recommendationsCount,
}) => {
    const [isAudioMenuOpen, setIsAudioMenuOpen] = useState(false);
    // Inline (not portalled) so it also shows while the presenter is in native fullscreen.
    const [isEndConfirmOpen, setIsEndConfirmOpen] = useState(false);
    const endSession = (sendResults: boolean) => {
        setIsEndConfirmOpen(false);
        onEndSession({ sendResults });
    };
    useEffect(() => {
        if (endConfirmRequest && isLiveSession) setIsEndConfirmOpen(true);
    }, [endConfirmRequest, isLiveSession]);
    const qrRef = useRef<HTMLDivElement>(null); // Ref for QR code display

    // Corrected invitationLink construction
    const invitationLink = `https://${import.meta.env.VITE_ENGAGE_DOMAIN || 'engage.vacademy.io'}/${inviteCode}`;

    useEffect(() => {
        if (!inviteCode || !invitationLink || !qrRef.current) {
            return; // Exit if there's no link or ref isn't ready
        }

        try {
            qrCodeInstance.update({ data: invitationLink });
            qrRef.current.innerHTML = '';
            qrCodeInstance.append(qrRef.current);
        } catch (error) {
            console.error('Error during QR code generation/append:', error);
        }
    }, [invitationLink]);

    const handleCopyInvite = () => {
        if (navigator.clipboard) {
            navigator.clipboard
                .writeText(invitationLink)
                .then(() => toast.success('Invite link copied'))
                .catch(() => toast.error('Failed to copy link.'));
        } else {
            toast.error('Clipboard not available.');
        }
    };

    const connection =
        sseStatus === 'connected'
            ? { Mark: WifiHigh, label: 'Connected', tone: 'text-success-300' }
            : sseStatus === 'connecting'
              ? { Mark: CircleNotch, label: 'Connecting', tone: 'animate-spin text-warning-300' }
              : { Mark: WifiSlash, label: 'Disconnected', tone: 'text-danger-300' };
    const transcriptLabel = isTranscribing
        ? 'Transcribing...'
        : hasTranscript
          ? 'View Transcript'
          : 'Generate Transcript';
    const TranscriptMark = isTranscribing ? CircleNotch : hasTranscript ? FileText : ChatText;

    return (
        <div
            style={{ height: STAGE_TOP }}
            className="fixed inset-x-0 top-0 z-[1001] flex items-center justify-between gap-x-4 border-b border-white/10 bg-neutral-900 px-4 text-white max-md:flex-wrap max-md:content-center lg:px-6"
        >
            {/* The session: live mark, connection, recording, how to join */}
            <div className="flex min-w-0 items-center gap-4 max-md:w-full">
                <span className="flex items-center gap-2">
                    <span className="size-2 shrink-0 rounded-full bg-danger-500" aria-hidden />
                    <span className="whitespace-nowrap text-body font-semibold max-lg:hidden">
                        Live {PRODUCT_NAME}
                    </span>
                </span>

                <span
                    className="flex items-center gap-1.5 text-caption text-white/80"
                    title={connection.label}
                >
                    <connection.Mark size={16} className={connection.tone} aria-hidden />
                    {/* Only worth words when something is wrong; the mark is enough otherwise. */}
                    <span
                        className={
                            sseStatus === 'connected' ? 'hidden 2xl:inline' : 'max-md:sr-only'
                        }
                    >
                        {connection.label}
                    </span>
                </span>

                {isAudioRecording && (
                    <span className="flex items-center gap-1.5 whitespace-nowrap rounded-md bg-danger-600 px-2 py-1 text-caption font-medium">
                        <Microphone size={14} aria-hidden />
                        REC
                        <span className="tabular-nums">{formatDuration(recordingDuration)}</span>
                        {isAudioPaused && <span>(Paused)</span>}
                    </span>
                )}

                {/* QR code with the invite code (live sessions only). Pointing at it enlarges it. */}
                {inviteCode && (
                    <div className="group relative flex cursor-help items-center gap-3 hover:z-50 max-md:ms-auto">
                        <div className="relative z-50 origin-top-left transition-transform duration-300 group-hover:translate-x-12 group-hover:translate-y-12 group-hover:scale-[3] motion-reduce:transition-none">
                            <div
                                ref={qrRef}
                                className="flex items-center justify-center overflow-hidden rounded-md bg-white p-1 group-hover:shadow-lg"
                                style={{
                                    width: '56px',
                                    height: '56px',
                                }}
                            />
                        </div>
                        <div className="flex flex-col">
                            <span className="whitespace-nowrap text-caption text-white/70 max-lg:hidden">
                                Scan to Join
                            </span>
                            <span className="text-body font-semibold tracking-wider">
                                {inviteCode}
                            </span>
                        </div>
                        <Button
                            variant="ghost"
                            size="icon"
                            onClick={handleCopyInvite}
                            className={cn(STAGE_ICON_BUTTON, 'size-8')}
                            title="Copy Invite Link"
                        >
                            <Copy size={16} />
                        </Button>
                    </div>
                )}
            </div>

            <p className="shrink-0 whitespace-nowrap text-body tabular-nums text-white/70">
                <span className="max-lg:hidden">Slide </span>
                <span className="font-semibold text-white">{currentSlideIndex + 1}</span> /{' '}
                {totalSlides}
            </p>

            <div className="relative flex shrink-0 items-center gap-1">
                {isAudioRecording &&
                    (onPauseAudio || onResumeAudio || (audioBlobUrl && onDownloadAudio)) && (
                        <DropdownMenu open={isAudioMenuOpen} onOpenChange={setIsAudioMenuOpen}>
                            <DropdownMenuTrigger asChild>
                                <Button
                                    variant="ghost"
                                    size="icon"
                                    className={cn(STAGE_ICON_BUTTON, 'size-9')}
                                    title="Audio Options"
                                >
                                    <Faders size={18} />
                                </Button>
                            </DropdownMenuTrigger>
                            <DropdownMenuContent align="end" className="z-[1002]">
                                {isAudioRecording && !isAudioPaused && onPauseAudio && (
                                    <DropdownMenuItem onClick={onPauseAudio}>
                                        <PauseCircle size={16} />
                                        Pause Recording
                                    </DropdownMenuItem>
                                )}
                                {isAudioRecording && isAudioPaused && onResumeAudio && (
                                    <DropdownMenuItem onClick={onResumeAudio}>
                                        <PlayIcon size={16} />
                                        Resume Recording
                                    </DropdownMenuItem>
                                )}
                                {/* Show download if a download function is provided and recording is active/has been active */}
                                {isAudioRecording && onDownloadAudio && (
                                    <>
                                        <DropdownMenuItem onClick={() => onDownloadAudio('webm')}>
                                            <Download size={16} />
                                            Download as WebM
                                        </DropdownMenuItem>
                                        <DropdownMenuItem onClick={() => onDownloadAudio('mp3')}>
                                            <Download size={16} />
                                            Download as MP3
                                        </DropdownMenuItem>
                                    </>
                                )}
                                {isAudioRecording && onGenerateTranscript && (
                                    <DropdownMenuItem
                                        onClick={onGenerateTranscript}
                                        disabled={isTranscribing}
                                    >
                                        <TranscriptMark
                                            size={16}
                                            className={cn(isTranscribing && 'animate-spin')}
                                        />
                                        {transcriptLabel}
                                    </DropdownMenuItem>
                                )}
                            </DropdownMenuContent>
                        </DropdownMenu>
                    )}

                <Button
                    variant="ghost"
                    onClick={onToggleParticipantsView}
                    aria-pressed={isParticipantsPanelOpen}
                    className={cn(STAGE_BUTTON, isParticipantsPanelOpen && STAGE_BUTTON_ON)}
                    title="Toggle Participants Panel"
                >
                    <Users size={18} />
                    <span className="hidden tabular-nums sm:inline">
                        {participantsCount}
                        {leftParticipantsCount > 0 && (
                            <span className="ms-1 font-normal text-white/70 max-lg:hidden">
                                · {leftParticipantsCount} left
                            </span>
                        )}
                    </span>
                </Button>

                {onToggleRecommendations && (
                    <Button
                        variant="ghost"
                        onClick={onToggleRecommendations}
                        aria-pressed={isRecommendationsPanelOpen}
                        className={cn(STAGE_BUTTON, isRecommendationsPanelOpen && STAGE_BUTTON_ON)}
                        title="Toggle AI Recommendations"
                    >
                        <Lightbulb size={18} />
                        <span className="hidden sm:inline">
                            {recommendationsCount !== undefined && recommendationsCount > 0 && (
                                <span className="tabular-nums">{recommendationsCount} </span>
                            )}
                            <span className="hidden xl:inline">AI Ideas</span>
                        </span>
                    </Button>
                )}

                <Button
                    variant="ghost"
                    onClick={onToggleWhiteboard}
                    aria-pressed={isWhiteboardOpen}
                    className={cn(STAGE_BUTTON, isWhiteboardOpen && STAGE_BUTTON_ON)}
                    title="Toggle Whiteboard"
                >
                    <PencilSimpleLine size={18} />
                    <span className="hidden xl:inline">Whiteboard</span>
                </Button>

                {onGenerateTranscript && (
                    <Button
                        variant="ghost"
                        onClick={onGenerateTranscript}
                        disabled={isTranscribing}
                        className={STAGE_BUTTON}
                        title={transcriptLabel}
                    >
                        <TranscriptMark
                            size={18}
                            className={cn(isTranscribing && 'animate-spin')}
                        />
                        <span className="hidden xl:inline">
                            {isTranscribing ? 'Transcribing...' : 'Transcript'}
                        </span>
                    </Button>
                )}

                <div className="relative ms-2">
                    <Button
                        variant="destructive"
                        onClick={() =>
                            isLiveSession ? setIsEndConfirmOpen((open) => !open) : onEndSession()
                        }
                        disabled={isEndingSession}
                        title="End Session"
                    >
                        {isEndingSession ? (
                            <CircleNotch size={16} className="animate-spin" />
                        ) : (
                            <>
                                <X size={16} />
                                <span className="hidden sm:inline">
                                    {isLiveSession ? 'End Session' : 'Exit Preview'}
                                </span>
                            </>
                        )}
                    </Button>
                    {isEndConfirmOpen && isLiveSession && (
                        <div
                            role="alertdialog"
                            aria-label="End the live session"
                            className="absolute end-0 top-12 z-50 w-72 space-y-3 rounded-xl border border-neutral-200 bg-white p-4 text-neutral-900 shadow-lg"
                        >
                            <p className="text-body font-semibold">End the session for everyone?</p>
                            <p className="text-caption text-neutral-600">
                                Participants can no longer answer. You can email each participant who
                                joined with an email address their results.
                            </p>
                            <div className="flex flex-col gap-2">
                                <Button
                                    variant="destructive"
                                    disabled={isEndingSession}
                                    onClick={() => endSession(false)}
                                >
                                    End session
                                </Button>
                                <Button
                                    variant="outline"
                                    disabled={isEndingSession}
                                    onClick={() => endSession(true)}
                                >
                                    End and email results
                                </Button>
                                <Button variant="ghost" onClick={() => setIsEndConfirmOpen(false)}>
                                    Keep presenting
                                </Button>
                            </div>
                        </div>
                    )}
                </div>
            </div>
        </div>
    );
};

/* eslint-disable */
// @ts-nocheck
'use client';

import React, { useState, useEffect, useRef, useCallback } from 'react';
import { SlideRenderer } from './SlideRenderer'; // Assuming SlideRenderer is in the same directory
import { LiveSessionActionBar } from './components/LiveSessionActionBar';
import { useSlideStore } from '@/stores/Slides/useSlideStore'; // For participants count, total slides (optional)
import type { Slide as AppSlide } from './utils/types';
import { Button } from '@/components/ui/button';
import { ChevronLeft, ChevronRight, Maximize, Minimize, X, Tv2 } from 'lucide-react';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance'; // For API calls
import { toast } from 'sonner'; // For notifications
import { ParticipantsSidePanel } from '../slides/components/ParticipantsSidePanel'; // Implied import for ParticipantsSidePanel component
import { RecommendationsSidePanel } from './components/RecommendationsSidePanel'; // New import for recommendations
import { QuickQuestionFAB, type InsertionBehavior } from './components/QuickQuestionFAB';
import { ResponseOverlay } from './components/ResponseOverlay';
import { SlideTypeEnum } from './utils/types';
import { SessionExcalidrawOverlay } from './components/SessionExcalidrawOverlay';
import { createPresenterSse } from './utils/presenterSseCore';
import {
    ENGAGE_ADMIN_URL,
    engageErrorMessage,
    isStreamKeyRefused,
    presenterStreamUrl,
} from './utils/presenterAuth';
import { isActiveParticipant } from './utils/liveSession';
import { GameShowLiveView, type GameShowLiveViewHandle, type GameSyncFact } from './components/GameShowLiveView';
import type { GameAnswerCount } from './game-show/types';
import { classicRankingSeconds } from './game-show/gameShowModel';

// Define Participant interface (copied from ParticipantsSidePanel)
interface Participant {
    username: string;
    user_id?: string | null;
    name?: string | null;
    email?: string | null;
    status: string;
    joined_at?: string; // ISO string
    last_active_at?: string; // ISO string, for INACTIVE participants
}

interface MinimalSessionDetails {
    session_id: string;
    invite_code: string;
    // other fields from SlideEditorComponent's sessionDetails state if needed
}

const MOVE_SLIDE_API_URL = `${ENGAGE_ADMIN_URL}/move`;
/** Join / leave toasts are grouped over this window instead of one toast per person. */
const PRESENCE_TOAST_WINDOW_MS = 4000;

interface ActualPresentationDisplayProps {
    slides: AppSlide[];
    initialSlideId?: string;
    liveSessionData: MinimalSessionDetails | null;
    onVoltExit: (options?: { sendResults?: boolean }) => void;
    isAudioRecording?: boolean;
    isAudioPaused?: boolean;
    audioBlobUrl?: string | null;
    onPauseAudio?: () => void;
    onResumeAudio?: () => void;
    onDownloadAudio?: (format?: 'webm' | 'mp3') => void;
    recordingDuration?: number;
    isEndingSession?: boolean;
    /** The server finished the session (seen on the presenter stream). */
    onSessionFinished?: () => void;

    // Props that will be passed to ParticipantsSidePanel if it's rendered as a child
    // and needs to be controlled from here regarding its visibility.
    isParticipantsPanelOpen?: boolean;
    onToggleParticipantsPanel?: () => void;
    onAddQuickQuestion?: (slideData: AppSlide, insertionBehavior: InsertionBehavior) => void;
    onGenerateTranscript?: () => void;
    isTranscribing?: boolean;
    hasTranscript?: boolean;
}

const displayName = (p: Participant) => p.name || p.username;

export const ActualPresentationDisplay: React.FC<ActualPresentationDisplayProps> = ({
    slides,
    initialSlideId,
    liveSessionData,
    onVoltExit,
    isAudioRecording,
    isAudioPaused,
    audioBlobUrl,
    onPauseAudio,
    onResumeAudio,
    onDownloadAudio,
    recordingDuration,
    isEndingSession,
    onSessionFinished,
    // Defaulting these if not provided, though they might be controlled by a parent of ActualPresentationDisplay
    isParticipantsPanelOpen = false,
    onToggleParticipantsPanel,
    onAddQuickQuestion,
    onGenerateTranscript,
    isTranscribing,
    hasTranscript,
}) => {
    const { setCurrentSlideId: setGlobalCurrentSlideId, recommendationBatches } = useSlideStore();
    const [currentSlideId, setCurrentSlideId] = useState<string | undefined>(initialSlideId);
    const [isWhiteboardOpen, setIsWhiteboardOpen] = useState(false);
    const [isRecommendationsPanelOpen, setIsRecommendationsPanelOpen] = useState(false);
    const [isFullscreen, setIsFullscreen] = useState(false);
    const presentationContainerRef = useRef<HTMLDivElement>(null);

    // State for SSE managed participants and connection status
    const [participantsList, setParticipantsList] = useState<Participant[]>([]);
    const [sseStatus, setSseStatus] = useState<'connecting' | 'connected' | 'disconnected'>('disconnected');
    // Game Show only (opt-in, game_mode GAME_SHOW): server facts for the stage.
    const isGameShow = (liveSessionData as any)?.game_mode === 'GAME_SHOW';
    // Podium "End session" opens the action bar's end confirm (bumped counter).
    const [endConfirmRequest, setEndConfirmRequest] = useState(0);
    const [gameSync, setGameSync] = useState<GameSyncFact | null>(null);
    const [gameAnswerCount, setGameAnswerCount] = useState<GameAnswerCount | null>(null);
    const gameViewRef = useRef<GameShowLiveViewHandle>(null);
    /** Game Show: slide of the latest move; an older move's late reply is not timing. */
    const latestMoveTargetRef = useRef<string | null>(null);
    const onSessionFinishedRef = useRef(onSessionFinished);
    onSessionFinishedRef.current = onSessionFinished;

    // New useEffect to keep the global state in sync with the presentation view's active slide.
    useEffect(() => {
        if (currentSlideId) {
            setGlobalCurrentSlideId(currentSlideId);
        }
    }, [currentSlideId, setGlobalCurrentSlideId]);

    // Local state to keep track of slideStartTimestamp for timer
    const [localSlideStart, setLocalSlideStart] = useState<number | null>(
        liveSessionData?.slide_start_timestamp || null
    );

    // The start (and resume) response carries the server's start time of the first slide.
    useEffect(() => {
        if (liveSessionData?.slide_start_timestamp) {
            setLocalSlideStart(liveSessionData.slide_start_timestamp);
        }
    }, [liveSessionData?.slide_start_timestamp]);

    // Presenter stream: presenter key in the query (never the sign-in token), reconnect
    // with backoff and a heartbeat watchdog, and stop when the server says FINISHED.
    useEffect(() => {
        const sessionId = liveSessionData?.session_id;
        if (!sessionId) {
            setParticipantsList([]);
            setSseStatus('disconnected');
            return;
        }

        setParticipantsList([]);
        setSseStatus('connecting');
        let previous: Map<string, Participant> | null = null;
        let joined: string[] = [];
        let left: string[] = [];
        let toastTimer: number | undefined;

        const flushPresenceToasts = () => {
            toastTimer = undefined;
            if (joined.length === 1) toast.success(`${joined[0]} joined the session.`);
            else if (joined.length > 1) toast.success(`${joined.length} participants joined the session.`);
            if (left.length === 1) toast(`${left[0]} left the session.`);
            else if (left.length > 1) toast(`${left.length} participants left the session.`);
            joined = [];
            left = [];
        };

        const handleParticipants = (list: Participant[]) => {
            const next = new Map(list.map((p) => [p.user_id || p.username, p]));
            // The first list after (re)connecting is the baseline: no toasts for it.
            if (previous) {
                next.forEach((p, key) => {
                    const before = previous.get(key);
                    const activeNow = isActiveParticipant(p);
                    if (activeNow && (!before || !isActiveParticipant(before))) joined.push(displayName(p));
                    if (!activeNow && before && isActiveParticipant(before)) left.push(displayName(p));
                });
                if ((joined.length || left.length) && toastTimer === undefined) {
                    toastTimer = window.setTimeout(flushPresenceToasts, PRESENCE_TOAST_WINDOW_MS);
                }
            }
            previous = next;
            setParticipantsList(list);
        };

        const connection = createPresenterSse<Participant>(
            sessionId,
            {
                onParticipants: handleParticipants,
                onStatus: (status) => {
                    setSseStatus(
                        status === 'connected'
                            ? 'connected'
                            : status === 'closed'
                              ? 'disconnected'
                              : 'connecting'
                    );
                    if (status === 'reconnecting') previous = null; // new baseline after reconnect
                },
                onState: (state) => {
                    if (state?.sessionStatus === 'FINISHED') {
                        onSessionFinishedRef.current?.();
                    }
                    // Only Game Show sessions send these keys.
                    if (state && (state.game_phase !== undefined || state.answer_open_at !== undefined)) {
                        setGameSync({
                            currentSlideIndex: state.currentSlideIndex,
                            answerOpenAt: state.answer_open_at,
                            slideStartTimestamp: state.slideStartTimestamp,
                            gamePhase: state.game_phase,
                            serverTime: state.serverTime,
                            receivedAt: Date.now(),
                        });
                    }
                },
                onGameAnswerCount: (count) => setGameAnswerCount(count),
                onRefused: () => {
                    toast.error('This browser can no longer control that live session.');
                },
            },
            { streamUrl: presenterStreamUrl, isStreamKeyRefused, logTag: '[ActualPresentationDisplay]' }
        );

        return () => {
            window.clearTimeout(toastTimer);
            connection.close();
            setSseStatus('disconnected');
        };
    }, [liveSessionData?.session_id]); // Effect reruns if session_id changes

    useEffect(() => {
        const isCurrentSlideValid = slides.some(s => s.id === currentSlideId);

        if (!isCurrentSlideValid) {
            // If the current slide ID is no longer in the list (e.g., it was deleted),
            // fall back to the initialSlideId or the first slide.
            if (initialSlideId && slides.some(s => s.id === initialSlideId)) {
                setCurrentSlideId(initialSlideId);
            } else if (slides.length > 0) {
                setCurrentSlideId(slides[0].id);
            } else {
                setCurrentSlideId(undefined);
            }
        }
        // If the current slide is still valid, we do nothing, preserving the user's position.
    }, [slides, initialSlideId, currentSlideId]);

    const currentSlideIndex = slides.findIndex((s) => s.id === currentSlideId);
    const currentSlideData = slides[currentSlideIndex];
    const isQuestionSlideForResponses =
        currentSlideData?.type === SlideTypeEnum.Quiz ||
        currentSlideData?.type === SlideTypeEnum.Feedback;

    // The session's own slide list, in the order the server indexes it (move_to).
    const sessionSlides = React.useMemo(() => {
        const list = (liveSessionData as any)?.slides?.added_slides;
        if (!Array.isArray(list)) return [];
        return [...list].sort((a: any, b: any) => (a.slide_order ?? 0) - (b.slide_order ?? 0));
    }, [liveSessionData]);

    // Extract the added_question for the current slide from the live session data.
    // The session API returns options with real DB UUIDs, which we need for matching
    // participant responses in LeaderboardModal and ResponseDistributionModal.
    const currentAddedQuestion = React.useMemo(() => {
        const sessionSlide = sessionSlides.find((s: any) => s.id === currentSlideId);
        return sessionSlide?.added_question || null;
    }, [sessionSlides, currentSlideId]);

    // Calculate total recommendations count
    const totalRecommendations = recommendationBatches.reduce((sum, batch) => sum + batch.slides.length, 0);

    const activeParticipantsCount = participantsList.filter(isActiveParticipant).length;
    const leftParticipantsCount = participantsList.length - activeParticipantsCount;

    /** Index the server uses for a slide; the local position when the list is unknown. */
    const serverIndexOf = (slideId: string, localIndex: number) => {
        if (sessionSlides.length > 0) {
            const index = sessionSlides.findIndex((s: any) => s.id === slideId);
            if (index >= 0) return index;
        }
        return localIndex;
    };

    const goToSlideAt = async (targetIndex: number) => {
        if (targetIndex < 0 || targetIndex >= slides.length) return;
        const target = slides[targetIndex];
        if (!target) return;
        setCurrentSlideId(target.id);
        if (!liveSessionData?.session_id) return;
        latestMoveTargetRef.current = target.id;
        const moveTo = serverIndexOf(target.id, targetIndex);
        try {
            const res = await authenticatedAxiosInstance.post(MOVE_SLIDE_API_URL, {
                session_id: liveSessionData.session_id,
                move_to: moveTo,
            });
            if (res.data?.slide_start_timestamp) {
                setLocalSlideStart(res.data.slide_start_timestamp);
            }
            // Replies can arrive out of order: only the latest move's reply may replace the fact.
            if (res.data?.game_mode === 'GAME_SHOW' && latestMoveTargetRef.current === target.id) {
                setGameSync({
                    currentSlideIndex: res.data.current_slide_index,
                    answerOpenAt: res.data.answer_open_at,
                    slideStartTimestamp: res.data.slide_start_timestamp,
                    gamePhase: res.data.game_phase,
                    serverTime: res.data.server_time,
                    receivedAt: Date.now(),
                });
            }
        } catch (error) {
            console.error('Error moving slide (API):', error);
            toast.error(engageErrorMessage(error, 'Failed to sync slide change with server.'));
        }
    };

    const goToNextSlide = () => goToSlideAt(currentSlideIndex + 1);
    const goToPreviousSlide = () => goToSlideAt(currentSlideIndex - 1);

    // Keyboard and presentation clickers: arrows, PageUp/PageDown, Space.
    const navigateRef = useRef({ next: goToNextSlide, prev: goToPreviousSlide });
    navigateRef.current = { next: goToNextSlide, prev: goToPreviousSlide };
    if (isGameShow) {
        // Space / → advance the current game step (End question → reveal → scoreboard → next).
        navigateRef.current.next = () =>
            gameViewRef.current ? gameViewRef.current.advance() : goToNextSlide();
        navigateRef.current.prev = () =>
            gameViewRef.current ? gameViewRef.current.retreat() : goToPreviousSlide();
    }
    const keyboardBlocked = isWhiteboardOpen;
    useEffect(() => {
        if (keyboardBlocked) return undefined;
        const onKeyDown = (event: KeyboardEvent) => {
            if (event.defaultPrevented || event.altKey || event.ctrlKey || event.metaKey) return;
            const target = event.target as HTMLElement | null;
            if (
                target &&
                (target.isContentEditable ||
                    ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName) ||
                    target.closest('[role="dialog"], [contenteditable="true"]'))
            ) {
                return; // typing, or a dialog is open
            }
            const isSpace = event.key === ' ' || event.key === 'Spacebar';
            // Space on a focused button or link activates it, as before.
            if (isSpace && target?.closest('button, a, [role="button"]')) return;
            if (['ArrowRight', 'PageDown', ' ', 'Spacebar'].includes(event.key)) {
                event.preventDefault();
                if (!event.repeat) void navigateRef.current.next();
            } else if (['ArrowLeft', 'PageUp'].includes(event.key)) {
                event.preventDefault();
                if (!event.repeat) void navigateRef.current.prev();
            }
        };
        window.addEventListener('keydown', onKeyDown);
        return () => window.removeEventListener('keydown', onKeyDown);
    }, [keyboardBlocked]);

    const handleDownloadAudio = (format: 'webm' | 'mp3' = 'webm') => {
        if (onDownloadAudio) {
            onDownloadAudio(format); // Pass the format to the function received from props
        } else {
            toast.error("Download function not available.");
        }
    };

    const toggleFullscreen = () => {
        if (!presentationContainerRef.current) return;
        const doc = document as any;
        const container = presentationContainerRef.current as any;

        if (!isFullscreen) {
            const requestFS = container.requestFullscreen || container.webkitRequestFullscreen || container.mozRequestFullScreen || container.msRequestFullscreen;
            if (requestFS) {
                const promise = requestFS.call(container);
                if (promise && promise.then) {
                    promise.catch((err: any) => {
                        console.error(`Error attempting to enable full-screen mode: ${err.message} (${err.name})`);
                    });
                }
            }
            setIsFullscreen(true);
        } else {
            const exitFS = doc.exitFullscreen || doc.webkitExitFullscreen || doc.mozCancelFullScreen || doc.msExitFullscreen;
            const isNativeFullscreen = !!(doc.fullscreenElement || doc.webkitFullscreenElement || doc.mozFullScreenElement || doc.msFullscreenElement);

            if (exitFS && isNativeFullscreen) {
                exitFS.call(doc);
            }
            setIsFullscreen(false);
        }
    };

    useEffect(() => {
        const handleFullscreenChange = () => {
            const doc = document as any;
            const isNativeFullscreen = !!(doc.fullscreenElement || doc.webkitFullscreenElement || doc.mozFullScreenElement || doc.msFullscreenElement);
            if (!isNativeFullscreen) {
                setIsFullscreen(false);
            } else {
                setIsFullscreen(true);
            }
        };
        document.addEventListener('fullscreenchange', handleFullscreenChange);
        document.addEventListener('webkitfullscreenchange', handleFullscreenChange);
        document.addEventListener('mozfullscreenchange', handleFullscreenChange);
        document.addEventListener('MSFullscreenChange', handleFullscreenChange);
        return () => {
            document.removeEventListener('fullscreenchange', handleFullscreenChange);
            document.removeEventListener('webkitfullscreenchange', handleFullscreenChange);
            document.removeEventListener('mozfullscreenchange', handleFullscreenChange);
            document.removeEventListener('MSFullscreenChange', handleFullscreenChange);
        };
    }, []);


    if (!currentSlideData) {
        return (
            <div className="flex h-screen w-screen flex-col items-center justify-center bg-gradient-to-br from-slate-900 via-slate-800 to-slate-900 text-white relative overflow-hidden">
                {/* Ambient background effects */}
                <div className="absolute inset-0 bg-gradient-to-r from-blue-900/10 via-transparent to-purple-900/10 pointer-events-none" />
                <div className="absolute top-1/4 left-1/4 w-96 h-96 bg-blue-500/5 rounded-full blur-3xl animate-pulse" />
                <div className="absolute bottom-1/4 right-1/4 w-96 h-96 bg-purple-500/5 rounded-full blur-3xl animate-pulse" style={{ animationDelay: '2s' }} />

                <div className="relative z-10 text-center">
                    <div className="mb-6 p-4 rounded-full bg-white/10 backdrop-blur-sm border border-white/20 w-fit mx-auto">
                        <Tv2 size={48} className="text-orange-400" />
                    </div>
                    <h2 className="text-2xl font-bold mb-2 bg-gradient-to-r from-white to-white/80 bg-clip-text text-transparent">
                        No Slide Available
                    </h2>
                    <p className="text-white/60 mb-8 max-w-md">
                        No slide to display or slide not found. Please check your presentation content.
                    </p>
                    <Button
                        onClick={() => onVoltExit()}
                        className="bg-gradient-to-r from-red-500 to-red-600 hover:from-red-600 hover:to-red-700 border border-red-400/30 text-white font-semibold backdrop-blur-sm transition-all duration-300 ease-out hover:scale-105 shadow-lg shadow-red-500/25 px-6 py-3 rounded-xl"
                    >
                        <X size={16} className="mr-2" />
                        Exit Session
                    </Button>
                </div>
            </div>
        );
    }

    return (
        <div data-assistant-fab="avoid" ref={presentationContainerRef} className="flex h-screen w-screen flex-col bg-gradient-to-br from-slate-900 via-slate-800 to-slate-900 outline-none relative overflow-hidden">
            {/* Ambient background effects */}
            <div className="absolute inset-0 bg-gradient-to-r from-blue-900/10 via-transparent to-purple-900/10 pointer-events-none" />
            <div className="absolute top-0 left-1/4 w-96 h-96 bg-blue-500/5 rounded-full blur-3xl animate-pulse" />
            <div className="absolute bottom-0 right-1/4 w-96 h-96 bg-purple-500/5 rounded-full blur-3xl animate-pulse" style={{ animationDelay: '2s' }} />

            <LiveSessionActionBar
                inviteCode={liveSessionData?.invite_code || ''}
                currentSlideIndex={currentSlideIndex}
                totalSlides={slides.length}
                participantsCount={activeParticipantsCount}
                leftParticipantsCount={leftParticipantsCount}
                onToggleParticipantsView={() => onToggleParticipantsPanel && onToggleParticipantsPanel()}
                isParticipantsPanelOpen={isParticipantsPanelOpen}
                onToggleWhiteboard={() => setIsWhiteboardOpen(!isWhiteboardOpen)}
                isWhiteboardOpen={isWhiteboardOpen}
                onEndSession={onVoltExit}
                endConfirmRequest={endConfirmRequest}
                isLiveSession={!!liveSessionData?.session_id}
                isEndingSession={isEndingSession}
                isAudioRecording={isAudioRecording}
                isAudioPaused={isAudioPaused}
                onPauseAudio={onPauseAudio}
                onResumeAudio={onResumeAudio}
                audioBlobUrl={audioBlobUrl}
                onDownloadAudio={handleDownloadAudio}
                recordingDuration={recordingDuration}
                sseStatus={sseStatus}
                onGenerateTranscript={onGenerateTranscript}
                isTranscribing={isTranscribing}
                hasTranscript={hasTranscript}
                onToggleRecommendations={() => setIsRecommendationsPanelOpen(!isRecommendationsPanelOpen)}
                isRecommendationsPanelOpen={isRecommendationsPanelOpen}
                recommendationsCount={totalRecommendations}
            />

            {isGameShow && liveSessionData && (
                <GameShowLiveView
                    ref={gameViewRef}
                    liveSessionData={liveSessionData as any}
                    slideIds={slides.map((s) => s.id)}
                    currentSlideId={currentSlideId}
                    gameSync={gameSync}
                    answerCount={gameAnswerCount}
                    activePlayers={activeParticipantsCount}
                    onPrev={goToPreviousSlide}
                    onNext={goToNextSlide}
                    // Same confirm as the action bar (End / End and email results / Keep presenting).
                    onEndSession={() => setEndConfirmRequest((n) => n + 1)}
                    isEndingSession={isEndingSession}
                    isFullscreen={isFullscreen}
                    onToggleFullscreen={toggleFullscreen}
                />
            )}

            {/* Main content area for the slide */}
            {!isGameShow && (
            <div className="flex-grow overflow-hidden relative transition-all duration-300 ease-in-out" style={{ paddingTop: '4rem' }}>
                <div className="h-full w-full relative">
                    {/* Slide container with modern styling */}
                    <div className="absolute inset-4 md:inset-8 lg:inset-12 xl:inset-16 2xl:inset-20">
                        <div className="h-full w-full bg-white/95 backdrop-blur-sm rounded-2xl lg:rounded-3xl shadow-2xl border border-white/20 overflow-hidden transition-all duration-500 ease-out transform hover:shadow-3xl">
                            {/* Subtle border glow */}
                            <div className="absolute inset-0 bg-gradient-to-r from-blue-500/10 via-transparent to-purple-500/10 rounded-2xl lg:rounded-3xl opacity-50" />

                            {/* Slide content */}
                            <div className="relative h-full w-full p-1">
                 {currentSlideId && (
                                    <div className="h-full w-full transition-opacity duration-300 ease-in-out">
                    <SlideRenderer currentSlideId={currentSlideId} editModeExcalidraw={false} editModeQuiz={false} />
                                    </div>
                )}
                            </div>
                        </div>
                    </div>
                </div>

                {isQuestionSlideForResponses && liveSessionData && currentSlideData && (
                    <div className="absolute inset-0 transition-all duration-300 ease-in-out z-10 pointer-events-none">
                        <ResponseOverlay
                            sessionId={liveSessionData.session_id}
                            slideData={currentSlideData}
                            slideStartTimestamp={localSlideStart}
                            defaultSecondsForQuestion={(liveSessionData as any).default_seconds_for_question || 0}
                            addedQuestion={currentAddedQuestion}
                            // Quiz slides only: feedback answers are not scored.
                            classicRankingSeconds={
                                currentSlideData.type === SlideTypeEnum.Quiz
                                    ? classicRankingSeconds(liveSessionData as any)
                                    : null
                            }
                        />
                    </div>
                )}
            </div>
            )}

            {/* Modern Bottom Navigation Controls */}
            {!isGameShow && (
            <div className="fixed bottom-4 left-1/2 transform -translate-x-1/2 z-[1002] transition-all duration-300 ease-in-out">
                <div className="flex items-center gap-3 bg-black/20 backdrop-blur-xl border border-white/10 rounded-2xl px-4 py-3 shadow-2xl">
                    {/* Previous button */}
                <Button
                    onClick={goToPreviousSlide}
                    disabled={currentSlideIndex === 0}
                    variant="ghost"
                    size="icon"
                        className="h-12 w-12 rounded-xl bg-white/10 hover:bg-white/20 disabled:bg-white/5 border border-white/10 text-white hover:text-white disabled:text-white/30 transition-all duration-200 ease-out hover:scale-105 disabled:scale-100 disabled:cursor-not-allowed shadow-lg"
                 >
                        <ChevronLeft size={24} className="transition-transform duration-200 group-hover:-translate-x-0.5" />
                </Button>

                    {/* Slide counter with modern styling */}
                    <div className="px-6 py-2 bg-white/10 backdrop-blur-sm rounded-xl border border-white/10">
                        <span className="text-white font-medium text-sm lg:text-base tracking-wide">
                            <span className="font-mono text-blue-300">{currentSlideIndex + 1}</span>
                            <span className="text-white/60 mx-2">/</span>
                            <span className="font-mono text-white/80">{slides.length}</span>
                        </span>
                    </div>

                    {/* Fullscreen toggle */}
                <Button
                    onClick={toggleFullscreen}
                    variant="ghost"
                    size="icon"
                        className="h-12 w-12 rounded-xl bg-white/10 hover:bg-white/20 border border-white/10 text-white hover:text-white transition-all duration-200 ease-out hover:scale-105 shadow-lg"
                    title={isFullscreen ? "Exit Fullscreen" : "Enter Fullscreen"}
                >
                        {isFullscreen ?
                            <Minimize size={20} className="transition-transform duration-200" /> :
                            <Maximize size={20} className="transition-transform duration-200" />
                        }
                </Button>

                    {/* Next button */}
                <Button
                    onClick={goToNextSlide}
                    disabled={currentSlideIndex === slides.length - 1}
                    variant="ghost"
                    size="icon"
                        className="h-12 w-12 rounded-xl bg-white/10 hover:bg-white/20 disabled:bg-white/5 border border-white/10 text-white hover:text-white disabled:text-white/30 transition-all duration-200 ease-out hover:scale-105 disabled:scale-100 disabled:cursor-not-allowed shadow-lg"
                >
                        <ChevronRight size={24} className="transition-transform duration-200 group-hover:translate-x-0.5" />
                </Button>
                </div>
            </div>
            )}

            {/* Enhanced Floating Action Button for Quick Questions */}
            {liveSessionData?.session_id && onAddQuickQuestion && (
                <div className="fixed bottom-20 right-6 z-[1003] transition-all duration-300 ease-in-out">
                <QuickQuestionFAB onAddQuickQuestion={onAddQuickQuestion} />
                </div>
            )}

            {/* Enhanced Participants Side Panel */}
            {liveSessionData?.session_id && (
                <div className={`fixed inset-0 z-[1004] transition-all duration-300 ease-in-out ${isParticipantsPanelOpen ? 'pointer-events-auto' : 'pointer-events-none'}`}>
                    {/* Backdrop */}
                    <div className={`absolute inset-0 bg-black/20 backdrop-blur-sm transition-opacity duration-300 ${isParticipantsPanelOpen ? 'opacity-100' : 'opacity-0'}`} />

                <ParticipantsSidePanel
                    sessionId={liveSessionData.session_id}
                        isOpen={isParticipantsPanelOpen}
                        onClose={() => onToggleParticipantsPanel && onToggleParticipantsPanel()}
                        participants={participantsList}
                        sseStatus={sseStatus}
                        topOffset="4rem" // Height of the enhanced LiveSessionActionBar
                />
                </div>
            )}

            {/* Enhanced Whiteboard Overlay */}
            {isWhiteboardOpen && liveSessionData?.session_id && (
                <div className={`fixed inset-0 z-[1005] transition-all duration-300 ease-in-out ${isWhiteboardOpen ? 'pointer-events-auto' : 'pointer-events-none'}`}>
                    {/* Backdrop */}
                    <div className={`absolute inset-0 bg-black/30 backdrop-blur-sm transition-opacity duration-300 ${isWhiteboardOpen ? 'opacity-100' : 'opacity-0'}`} />

                <SessionExcalidrawOverlay
                    sessionId={liveSessionData.session_id}
                    isOpen={isWhiteboardOpen}
                    onClose={() => setIsWhiteboardOpen(false)}
                />
                </div>
            )}

            {/* Enhanced Recommendations Side Panel */}
            <div className={`fixed inset-0 z-[1007] transition-all duration-300 ease-in-out ${isRecommendationsPanelOpen ? 'pointer-events-auto' : 'pointer-events-none'}`}>
                {/* Backdrop */}
                <div className={`absolute inset-0 bg-black/20 backdrop-blur-sm transition-opacity duration-300 ${isRecommendationsPanelOpen ? 'opacity-100' : 'opacity-0'}`} />

                <RecommendationsSidePanel
                    isOpen={isRecommendationsPanelOpen}
                    onClose={() => setIsRecommendationsPanelOpen(false)}
                    onAddSlide={onAddQuickQuestion}
                    topOffset="4rem" // Height of the LiveSessionActionBar
                />
            </div>
        </div>
    );
};

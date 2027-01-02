/**
 * Web presenter, Game Show session: the presenting area under the live action bar.
 * Question slides run the reusable GameQuestionFlow (get ready → answers → close → reveal →
 * scoreboard), the last question offers the podium (POST /game/podium → GamePodium → End
 * session), and every other slide renders as in Classic inside the themed frame.
 *
 * ActualPresentationDisplay owns the presenter stream and the move calls; it passes the
 * latest server facts (gameSync) and the answered count here. Survives a refresh: the
 * server phase (CLOSED / REVEALED / PODIUM) rebuilds the step through the idempotent
 * reveal / podium calls.
 */
import { forwardRef, useCallback, useEffect, useImperativeHandle, useMemo, useRef, useState } from 'react';
import { toast } from 'sonner';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import { GameQuestionFlow } from '../game-show/GameQuestionFlow';
import type { GameQuestionFlowHandle } from '../game-show/GameQuestionFlow';
import { GamePodium } from '../game-show/GamePodium';
import type { GamePodiumHandle } from '../game-show/GamePodium';
import { GameStageFrame } from '../game-show/GameStageFrame';
import { GameThemeSwitcher } from '../game-show/GameThemeSwitcher';
import { createGameShowApi, gameErrorMessage } from '../game-show/gameShowApi';
import {
    leaderboardAutoSeconds,
    LEGACY_LEADERBOARD_AUTO_SECONDS,
    orderSessionSlides,
    parseGamePhase,
    questionSlideIds,
    ServerClock,
    toGameStageQuestion,
} from '../game-show/gameShowModel';
import type { GameSessionSlideLike } from '../game-show/gameShowModel';
import { playGameMoment, setStageMusic, stageSoundEngine, unlockStageSound } from '../game-show/gameSound';
import type { GameAnswerCount, GamePodiumPayload, GameSlideTiming } from '../game-show/types';
import type { GameThemeId } from '../game-theme';
import { presenterHeaders } from '../utils/presenterAuth';
import { SlideRenderer } from '../SlideRenderer';
import { STAGE_TOP } from './stage';

/** Server facts about the current slide, from a move/start response or the presenter stream. */
export interface GameSyncFact {
    currentSlideIndex?: number | null;
    answerOpenAt?: number | null;
    slideStartTimestamp?: number | null;
    gamePhase?: string | null;
    serverTime?: number | null;
    /** Local Date.now() when the fact arrived. */
    receivedAt: number;
}

export interface GameShowLiveViewProps {
    liveSessionData: {
        session_id: string;
        theme_id?: string | null;
        default_seconds_for_question?: number | null;
        scoreboard_each_question?: boolean | null;
        leaderboard_auto_seconds?: number | null;
        show_results_at_last_slide?: boolean | null;
        current_slide_index?: number | null;
        answer_open_at?: number | null;
        slide_start_timestamp?: number | null;
        game_phase?: string | null;
        server_time?: number | null;
        slides?: { added_slides?: GameSessionSlideLike[] | null } | null;
    };
    /** Local deck slides (what SlideRenderer shows). */
    slideIds: string[];
    currentSlideId?: string;
    gameSync: GameSyncFact | null;
    answerCount: GameAnswerCount | null;
    /** Players present (participants list), shown as N until the first game_answer_count of a slide. */
    activePlayers?: number;
    onPrev: () => void;
    onNext: () => void;
    onEndSession: () => void;
    isEndingSession?: boolean;
    isFullscreen?: boolean;
    onToggleFullscreen?: () => void;
}

export interface GameShowLiveViewHandle {
    /** Space / → : next game step, else next slide. */
    advance(): void;
    /** ← : previous slide, except on the podium (moving would drop the phones' final card). */
    retreat(): void;
}

export const GameShowLiveView = forwardRef<GameShowLiveViewHandle, GameShowLiveViewProps>(function GameShowLiveView(
    {
        liveSessionData,
        slideIds,
        currentSlideId,
        gameSync,
        answerCount,
        activePlayers,
        onPrev,
        onNext,
        onEndSession,
        isEndingSession,
        isFullscreen,
        onToggleFullscreen,
    },
    ref
) {
    const sessionId = liveSessionData.session_id;
    const [themeId, setThemeId] = useState<string | null | undefined>(liveSessionData.theme_id);
    const [podium, setPodium] = useState<GamePodiumPayload | null>(null);
    const [podiumLoading, setPodiumLoading] = useState(false);
    const [mountFact, setMountFact] = useState<GameSyncFact | null>(null);
    const flowRef = useRef<GameQuestionFlowHandle>(null);
    const podiumRef = useRef<GamePodiumHandle>(null);
    const clockRef = useRef<ServerClock>(new ServerClock());

    const api = useMemo(
        () =>
            createGameShowApi({
                baseUrl: BASE_URL,
                sessionId,
                http: authenticatedAxiosInstance,
                headers: () => presenterHeaders(sessionId),
            }),
        [sessionId]
    );

    const ordered = useMemo(
        () => orderSessionSlides(liveSessionData.slides?.added_slides),
        [liveSessionData.slides]
    );
    const questionIds = useMemo(() => questionSlideIds(ordered), [ordered]);
    const currentIndex = currentSlideId ? slideIds.indexOf(currentSlideId) : -1;
    const sessionSlide = ordered.find((s) => s.id === currentSlideId) ?? null;
    const question = useMemo(
        () =>
            toGameStageQuestion(sessionSlide, ordered, Number(liveSessionData.default_seconds_for_question) || 0),
        [sessionSlide, ordered, liveSessionData.default_seconds_for_question]
    );
    const isLastQuestion = !!question && questionIds.indexOf(question.slideId) === questionIds.length - 1;
    const hasNextSlide = currentIndex >= 0 && currentIndex < slideIds.length - 1;

    // ---- clock + current-slide timing from every fact we have ----
    const initialFact = useMemo<GameSyncFact>(
        () => ({
            currentSlideIndex: liveSessionData.current_slide_index,
            answerOpenAt: liveSessionData.answer_open_at,
            slideStartTimestamp: liveSessionData.slide_start_timestamp,
            gamePhase: liveSessionData.game_phase,
            serverTime: liveSessionData.server_time,
            receivedAt: Date.now(),
        }),
        // Only the first copy: later facts come through gameSync.
        // eslint-disable-next-line react-hooks/exhaustive-deps
        []
    );

    // A fresh read on mount lines the clock up (a resumed session's copy can be minutes old).
    useEffect(() => {
        let cancelled = false;
        authenticatedAxiosInstance
            .get(`${BASE_URL}/community-service/engage/learner/get-updated-details/${encodeURIComponent(sessionId)}`)
            .then((res) => {
                if (cancelled || !res?.data) return;
                const d = res.data as Record<string, unknown>;
                const receivedAt = Date.now();
                // Receive time, not the round-trip midpoint: ServerClock keeps the largest
                // sample, so one that can overshoot (slow upload) would stick for the session.
                clockRef.current.sample(d.server_time, receivedAt);
                setMountFact({
                    currentSlideIndex: typeof d.current_slide_index === 'number' ? d.current_slide_index : null,
                    slideStartTimestamp: typeof d.slide_start_timestamp === 'number' ? d.slide_start_timestamp : null,
                    serverTime: typeof d.server_time === 'number' ? d.server_time : null,
                    receivedAt,
                });
            })
            .catch(() => {
                /* the stream and move responses still sync the clock */
            });
        return () => {
            cancelled = true;
        };
    }, [sessionId]);

    useEffect(() => {
        clockRef.current.sample(initialFact.serverTime, initialFact.receivedAt);
    }, [initialFact]);
    useEffect(() => {
        if (gameSync) clockRef.current.sample(gameSync.serverTime, gameSync.receivedAt);
    }, [gameSync]);

    const serverNow = useCallback(() => clockRef.current.now(), []);

    // Facts from before the presenter last changed slide describe an older visit (or the
    // slide before): never time a question from them, or a stale clock could close the
    // wrong slide while the move is still in flight.
    const navRef = useRef<{ id: string | undefined; at: number }>({ id: currentSlideId, at: 0 });
    if (navRef.current.id !== currentSlideId) navRef.current = { id: currentSlideId, at: Date.now() };
    const navigatedAt = navRef.current.at;

    const timing: GameSlideTiming | null = useMemo(() => {
        if (!question) return null;
        // Newest fact about the current slide wins; a stream fact carries the phase.
        const facts = [initialFact, mountFact, gameSync]
            .filter((f): f is GameSyncFact => !!f && f.receivedAt >= navigatedAt)
            .filter((f) => typeof f.currentSlideIndex === 'number' && ordered[f.currentSlideIndex as number]?.id === question.slideId)
            .sort((a, b) => a.receivedAt - b.receivedAt);
        if (facts.length === 0) return null;
        let answerOpenAt: number | null = null;
        let phase = null as GameSlideTiming['phase'];
        facts.forEach((f) => {
            const openAt = f.answerOpenAt ?? f.slideStartTimestamp;
            if (typeof openAt === 'number') answerOpenAt = openAt;
            const p = parseGamePhase(f.gamePhase);
            if (p) phase = p;
        });
        return { slideId: question.slideId, answerOpenAt, phase };
    }, [question, initialFact, mountFact, gameSync, ordered, navigatedAt]);

    // The server pushes game_answer_count on answers and join/leave, not on a move: until the
    // first one for this slide, show 0 of the players we know about.
    const slideAnswerCount: GameAnswerCount | null = useMemo(() => {
        if (!question) return answerCount;
        if (answerCount && answerCount.slide_id === question.slideId) return answerCount;
        return { slide_id: question.slideId, answered: 0, players: activePlayers ?? 0 };
    }, [question, answerCount, activePlayers]);

    // ---- podium (also rebuilt after a refresh when the server says PODIUM) ----
    const showPodium = useCallback(async () => {
        if (podiumLoading) return;
        setPodiumLoading(true);
        try {
            const payload = await api.podium();
            setPodium(payload);
        } catch (error) {
            toast.error(gameErrorMessage(error, 'Could not show the podium.'));
        } finally {
            setPodiumLoading(false);
        }
    }, [api, podiumLoading]);

    const serverSaysPodium = [initialFact, gameSync].some((f) => f && parseGamePhase(f.gamePhase) === 'PODIUM');
    const [podiumFromRefresh, setPodiumFromRefresh] = useState(false);
    useEffect(() => {
        if (serverSaysPodium && !podium && !podiumFromRefresh) {
            setPodiumFromRefresh(true);
            void showPodium();
        }
    }, [serverSaysPodium, podium, podiumFromRefresh, showPodium]);

    // ---- sound: theme, unlock on the first gesture after a refresh, quiet on plain slides ----
    useEffect(() => {
        // setTheme needs no gesture; unlock() happens on the next click or key.
        if (themeId) stageSoundEngine().setTheme(themeId);
    }, [themeId]);
    useEffect(() => {
        const onGesture = () => unlockStageSound(themeId);
        window.addEventListener('pointerdown', onGesture, { once: true });
        window.addEventListener('keydown', onGesture, { once: true });
        return () => {
            window.removeEventListener('pointerdown', onGesture);
            window.removeEventListener('keydown', onGesture);
        };
    }, [themeId]);
    useEffect(() => {
        if (!question && !podium) setStageMusic(null);
    }, [question, podium, currentSlideId]);
    useEffect(() => () => setStageMusic(null), []);

    const handleTheme = async (id: GameThemeId) => {
        try {
            const res = await api.setTheme(id);
            setThemeId(res?.theme_id || id);
            playGameMoment('theme_switch');
        } catch (error) {
            toast.error(gameErrorMessage(error, 'Could not change the theme.'));
        }
    };

    const isLastSlide = currentIndex === slideIds.length - 1;
    // "Leaderboard at the end: Do not show" -> the game ends with a wrap-up, not a podium.
    const podiumLabel = liveSessionData.show_results_at_last_slide === false ? 'Finish' : 'Show podium';
    const plainNext = useCallback(() => {
        if (isLastSlide && questionIds.length > 0) void showPodium();
        else onNext();
    }, [isLastSlide, questionIds.length, showPodium, onNext]);

    const advance = useCallback(() => {
        if (podium) podiumRef.current?.advance();
        else if (question) flowRef.current?.advance();
        else plainNext();
    }, [podium, question, plainNext]);
    const retreat = useCallback(() => {
        if (!podium) onPrev();
    }, [podium, onPrev]);
    useImperativeHandle(ref, () => ({ advance, retreat }), [advance, retreat]);

    const prevButton = (
        <button type="button" className="gt-btn" onClick={onPrev} disabled={currentIndex <= 0}>
            ◀ Previous slide
        </button>
    );
    const fullscreenButton = onToggleFullscreen ? (
        <button type="button" className="gt-btn" onClick={onToggleFullscreen}>
            {isFullscreen ? 'Exit full screen' : 'Full screen'}
        </button>
    ) : null;

    let body;
    if (podium) {
        body = (
            <GamePodium
                ref={podiumRef}
                themeId={themeId}
                podium={podium}
                avatarImageUrl={api.avatarImageUrl}
                onEndSession={onEndSession}
                isEnding={isEndingSession}
                startWithTable={podiumFromRefresh}
            />
        );
    } else if (question) {
        body = (
            <GameQuestionFlow
                key={question.slideId}
                ref={flowRef}
                api={api}
                themeId={themeId}
                question={question}
                timing={timing}
                serverNow={serverNow}
                answerCount={slideAnswerCount}
                // "Leaderboard at the end: Do not show" hides ranks everywhere (phones get none),
                // so no top-5 with ranks between questions either.
                scoreboardEachQuestion={
                    liveSessionData.scoreboard_each_question !== false &&
                    liveSessionData.show_results_at_last_slide !== false
                }
                autoLeaderboardSeconds={
                    leaderboardAutoSeconds(liveSessionData.leaderboard_auto_seconds) ??
                    LEGACY_LEADERBOARD_AUTO_SECONDS
                }
                podiumLabel={podiumLabel}
                isLastQuestion={isLastQuestion}
                hasNextSlide={hasNextSlide}
                avatarImageUrl={api.avatarImageUrl}
                onNext={onNext}
                onShowPodium={() => void showPodium()}
                onError={(message) => toast.error(message)}
                leadingControls={
                    <>
                        {prevButton}
                        {fullscreenButton}
                    </>
                }
            />
        );
    } else {
        body = (
            <>
                <div className="gs-slide-card">
                    {currentSlideId ? (
                        <SlideRenderer
                            currentSlideId={currentSlideId}
                            editModeExcalidraw={false}
                            editModeQuiz={false}
                            onRegenerate={() => undefined}
                        />
                    ) : null}
                </div>
                <footer className="gs-controls">
                    {prevButton}
                    {fullscreenButton}
                    <span className="gt-chip">
                        {currentIndex + 1} / {slideIds.length}
                    </span>
                    {isLastSlide && questionIds.length > 0 ? (
                        <button type="button" className="gt-btn-primary gs-btn-big" disabled={podiumLoading} onClick={() => void showPodium()}>
                            {podiumLoading ? 'Loading…' : podiumLabel}
                        </button>
                    ) : (
                        <button type="button" className="gt-btn-primary gs-btn-big" disabled={!hasNextSlide} onClick={onNext}>
                            Next ▶
                        </button>
                    )}
                </footer>
            </>
        );
    }

    /**
     * After a mouse / touch use of a stage button or volume slider, give focus back to the
     * page so the clicker keeps driving the game: a focused slider swallows the arrow /
     * PageDown keys, and Space would press the focused button again (same as the panel).
     * Pointer only, so keyboard users keep their focus.
     */
    const releaseStageFocus = () => {
        window.setTimeout(() => {
            const active = document.activeElement as HTMLElement | null;
            if (active && active.matches('button, input[type="range"]') && active.closest('.gs-frame')) {
                active.blur();
            }
        }, 0);
    };

    return (
        <div
            className="relative flex-grow overflow-hidden"
            style={{ paddingTop: STAGE_TOP }}
            onPointerUp={releaseStageFocus}
        >
            <GameStageFrame
                themeId={themeId}
                intensity={podium ? 'hype' : 'normal'}
                cornerTools={podium ? null : <GameThemeSwitcher value={themeId} onChange={handleTheme} />}
            >
                {body}
            </GameStageFrame>
        </div>
    );
});

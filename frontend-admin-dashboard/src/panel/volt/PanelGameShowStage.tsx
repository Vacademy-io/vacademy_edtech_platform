/**
 * Game Show stage for the classroom panel (game_mode GAME_SHOW only): the slide area of
 * PanelVoltPresenter. Mirrors the web presenter's GameShowLiveView with the shared pieces:
 *   question slide  → GameQuestionFlow (get ready → answers → close → reveal → scoreboard)
 *   last question   → Show podium → POST /game/podium → GamePodium → End session (the
 *                     presenter's existing confirm + finish)
 *   any other slide → the panel's own slide renderer inside the themed frame
 * The panel footer (Home, join code, students, previous / next, End) stays below it.
 *
 * Timing comes from usePanelVoltSession (resume read, stream state, start and move
 * replies) and the one server clock per session. Facts from before the last slide change,
 * or about another slide, are ignored. Survives a refresh: the server phase (CLOSED /
 * REVEALED / PODIUM) rebuilds the step through the idempotent reveal / podium calls.
 */
import {
    forwardRef,
    useCallback,
    useEffect,
    useImperativeHandle,
    useMemo,
    useRef,
    useState,
    type ReactNode,
} from 'react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { GameQuestionFlow } from '@/components/common/slides/game-show/GameQuestionFlow';
import type { GameQuestionFlowHandle } from '@/components/common/slides/game-show/GameQuestionFlow';
import { GamePodium } from '@/components/common/slides/game-show/GamePodium';
import type { GamePodiumHandle } from '@/components/common/slides/game-show/GamePodium';
import { GameStageFrame } from '@/components/common/slides/game-show/GameStageFrame';
import { GameThemeSwitcher } from '@/components/common/slides/game-show/GameThemeSwitcher';
import { gameErrorMessage } from '@/components/common/slides/game-show/gameShowApi';
import {
    orderSessionSlides,
    parseGamePhase,
    questionSlideIds,
    toGameStageQuestion,
} from '@/components/common/slides/game-show/gameShowModel';
import {
    playGameMoment,
    setStageMusic,
    stageSoundEngine,
} from '@/components/common/slides/game-show/gameSound';
import type {
    GameAnswerCount,
    GamePodiumPayload,
    GameSlideTiming,
} from '@/components/common/slides/game-show/types';
import type { GameThemeId } from '@/components/common/slides/game-theme';
import { useUnlockStageSoundOnGesture } from './gameShowPanel';
import type { PanelVoltGame } from './usePanelVoltSession';
import { createPanelGameShowApi } from './voltApi';
import type { VoltWireSlide } from './types';

export interface PanelGameShowStageProps {
    sessionId: string;
    game: PanelVoltGame;
    /** The live session's slides (real option ids; slide_order = the server's index). */
    sessionSlides: VoltWireSlide[] | null | undefined;
    /** Ids of the panel deck's slides, in order (index = the server's slide index). */
    slideIds: string[];
    /** Deck index on screen. */
    index: number;
    defaultSecondsForQuestion: number;
    /** Students present: shown as N until the first game_answer_count of a question. */
    activePlayers: number;
    /** The panel's renderer for the slide on screen (non-question slides). */
    renderSlide: () => ReactNode;
    onPrev: () => void;
    onNext: () => void;
    /** Opens the presenter's End session confirm. */
    onEndSession: () => void;
}

export interface PanelGameShowStageHandle {
    /** Clicker / Space / → / footer next: the next game step, else the next slide. */
    advance(): void;
    /** ← / footer previous: previous slide, except on the podium (phones show their final card). */
    retreat(): void;
}

export const PanelGameShowStage = forwardRef<PanelGameShowStageHandle, PanelGameShowStageProps>(
    function PanelGameShowStage(
        {
            sessionId,
            game,
            sessionSlides,
            slideIds,
            index,
            defaultSecondsForQuestion,
            activePlayers,
            renderSlide,
            onPrev,
            onNext,
            onEndSession,
        },
        ref
    ) {
        const { t } = useTranslation('volt');
        const { themeId, setThemeId, facts, answerCount, serverNow, scoreboardEachQuestion } = game;
        const [podium, setPodium] = useState<GamePodiumPayload | null>(null);
        const [podiumLoading, setPodiumLoading] = useState(false);
        const [podiumFromRefresh, setPodiumFromRefresh] = useState(false);
        const flowRef = useRef<GameQuestionFlowHandle>(null);
        const podiumRef = useRef<GamePodiumHandle>(null);

        const api = useMemo(() => createPanelGameShowApi(sessionId), [sessionId]);

        const ordered = useMemo(() => orderSessionSlides(sessionSlides), [sessionSlides]);
        const questionIds = useMemo(() => questionSlideIds(ordered), [ordered]);
        const currentSlideId = slideIds[index];
        const sessionSlide = ordered.find((slide) => slide.id === currentSlideId) ?? null;
        const question = useMemo(
            () => toGameStageQuestion(sessionSlide, ordered, defaultSecondsForQuestion || 0),
            [sessionSlide, ordered, defaultSecondsForQuestion]
        );
        const isLastQuestion =
            !!question && questionIds.indexOf(question.slideId) === questionIds.length - 1;
        const hasNextSlide = index >= 0 && index < slideIds.length - 1;
        const isLastSlide = index === slideIds.length - 1;

        // Facts from before the last slide change describe an older visit (or the slide
        // before): never time a question from them, or a stale clock could close the wrong
        // slide while the (optimistic) move is still in flight.
        const navRef = useRef<{ id: string | undefined; at: number }>({
            id: currentSlideId,
            at: 0,
        });
        if (navRef.current.id !== currentSlideId) {
            navRef.current = { id: currentSlideId, at: Date.now() };
        }
        const navigatedAt = navRef.current.at;

        const timing: GameSlideTiming | null = useMemo(() => {
            if (!question) return null;
            let answerOpenAt: number | null = null;
            let phase: GameSlideTiming['phase'] = null;
            let any = false;
            // Oldest first: the newest fact about this slide wins, field by field.
            facts.forEach((fact) => {
                if (fact.receivedAt < navigatedAt) return;
                if (fact.currentSlideIndex === null) return;
                if (ordered[fact.currentSlideIndex]?.id !== question.slideId) return;
                any = true;
                const openAt = fact.answerOpenAt ?? fact.slideStartTimestamp;
                if (typeof openAt === 'number') answerOpenAt = openAt;
                const parsed = parseGamePhase(fact.gamePhase);
                if (parsed) phase = parsed;
            });
            return any ? { slideId: question.slideId, answerOpenAt, phase } : null;
        }, [question, facts, ordered, navigatedAt]);

        // game_answer_count comes on answers and join / leave, not on a move: until the first
        // one for this question, show 0 of the students we know about.
        const slideAnswerCount: GameAnswerCount | null = useMemo(() => {
            if (!question) return answerCount;
            if (answerCount && answerCount.slide_id === question.slideId) return answerCount;
            return { slide_id: question.slideId, answered: 0, players: activePlayers };
        }, [question, answerCount, activePlayers]);

        // ---- podium (also rebuilt after a refresh when the server says PODIUM) ----
        const showPodium = useCallback(async () => {
            if (podiumLoading) return;
            setPodiumLoading(true);
            try {
                setPodium(await api.podium());
            } catch (error) {
                toast.error(gameErrorMessage(error, t('game.podiumFailed')));
            } finally {
                setPodiumLoading(false);
            }
        }, [api, podiumLoading, t]);

        const serverSaysPodium = facts.some((fact) => parseGamePhase(fact.gamePhase) === 'PODIUM');
        useEffect(() => {
            if (serverSaysPodium && !podium && !podiumFromRefresh) {
                setPodiumFromRefresh(true);
                void showPodium();
            }
        }, [serverSaysPodium, podium, podiumFromRefresh, showPodium]);

        // ---- sound: theme, unlock on the first gesture after a refresh, quiet on plain slides ----
        useEffect(() => {
            if (themeId) stageSoundEngine().setTheme(themeId);
        }, [themeId]);
        useUnlockStageSoundOnGesture(themeId);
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
                toast.error(gameErrorMessage(error, t('game.themeFailed')));
            }
        };

        const showPodiumHere = isLastSlide && questionIds.length > 0;
        const plainNext = useCallback(() => {
            if (showPodiumHere) void showPodium();
            else onNext();
        }, [showPodiumHere, showPodium, onNext]);

        const advance = useCallback(() => {
            if (podium) podiumRef.current?.advance();
            else if (question) flowRef.current?.advance();
            else plainNext();
        }, [podium, question, plainNext]);
        const retreat = useCallback(() => {
            if (!podium) onPrev();
        }, [podium, onPrev]);
        useImperativeHandle(ref, () => ({ advance, retreat }), [advance, retreat]);

        let body;
        if (podium) {
            body = (
                <GamePodium
                    ref={podiumRef}
                    themeId={themeId}
                    podium={podium}
                    avatarImageUrl={api.avatarImageUrl}
                    onEndSession={onEndSession}
                    endLabel={t('present.end')}
                    startWithTable={podiumFromRefresh}
                    // The board's top bar and footer leave less height than a full screen.
                    pageSize={6}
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
                    // Ranks hidden (leaderboard at the end off): no top 5 with names either.
                    scoreboardEachQuestion={scoreboardEachQuestion && game.ranksShared}
                    autoLeaderboardSeconds={game.autoLeaderboardSeconds}
                    podiumLabel={game.ranksShared ? t('game.showPodium') : t('game.finishGame')}
                    isLastQuestion={isLastQuestion}
                    hasNextSlide={hasNextSlide}
                    avatarImageUrl={api.avatarImageUrl}
                    onNext={onNext}
                    onShowPodium={() => void showPodium()}
                    onError={(message) => toast.error(message)}
                />
            );
        } else {
            body = (
                <>
                    <div className="gs-slide-card">
                        <div className="absolute inset-0">{renderSlide()}</div>
                    </div>
                    {/* Same control row as the question screens; it also keeps the slide
                        clear of the sound / theme corners. */}
                    <footer className="gs-controls">
                        {showPodiumHere ? (
                            <button
                                type="button"
                                className="gt-btn-primary gs-btn-big"
                                disabled={podiumLoading}
                                onClick={() => void showPodium()}
                            >
                                {podiumLoading
                                    ? t('game.loading')
                                    : game.ranksShared
                                      ? t('game.showPodium')
                                      : t('game.finishGame')}
                            </button>
                        ) : (
                            <button
                                type="button"
                                className="gt-btn-primary gs-btn-big"
                                disabled={!hasNextSlide}
                                onClick={onNext}
                            >
                                {t('present.next')}
                            </button>
                        )}
                    </footer>
                </>
            );
        }

        return (
            <GameStageFrame
                themeId={themeId}
                intensity={podium ? 'hype' : 'normal'}
                cornerTools={
                    podium ? null : <GameThemeSwitcher value={themeId} onChange={handleTheme} />
                }
            >
                {body}
            </GameStageFrame>
        );
    }
);

export default PanelGameShowStage;

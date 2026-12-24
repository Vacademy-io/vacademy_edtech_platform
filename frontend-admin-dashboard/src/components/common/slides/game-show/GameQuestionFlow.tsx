/**
 * The whole big-screen flow for ONE question slide (mount it with key={slideId}):
 *   get ready 3-2-1 → answers open → time up / all in / End question → POST /game/close,
 *   "Time's up" ~1 s → POST /game/reveal → reveal → (scoreboard when scoreboard_each_question
 *   and the question is scored, by itself after leaderboard_auto_seconds) → onNext() /
 *   onShowPodium() on the last question.
 * Survives a refresh: when the server says the slide is CLOSED or REVEALED it goes straight
 * to the (idempotent, cached) reveal. advance() drives it from the keyboard (Space / →).
 */
import { forwardRef, useCallback, useEffect, useImperativeHandle, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { buildWordCloud, typedAnswersByParticipant, wordCloudAnswers } from '../utils/liveSession';
import type { TypedAnswer } from '../utils/liveSession';
import { gameErrorMessage } from './gameShowApi';
import type { GameShowApi } from './gameShowApi';
import { isChoiceQuestion, LEGACY_LEADERBOARD_AUTO_SECONDS } from './gameShowModel';
import { GameQuestionStage } from './GameQuestionStage';
import type { GameCloseReason } from './GameQuestionStage';
import { GameReveal } from './GameReveal';
import type { GameWordCloudWord } from './GameReveal';
import { GameScoreboard } from './GameScoreboard';
import type { GameAnswerCount, GameRevealPayload, GameSlideTiming, GameStageQuestion } from './types';

export interface GameQuestionFlowProps {
    api: GameShowApi;
    themeId?: string | null;
    question: GameStageQuestion;
    /** Server timing of the current slide; used only when timing.slideId === question.slideId. */
    timing: GameSlideTiming | null;
    /** Server clock (ServerClock.now). */
    serverNow: () => number;
    answerCount?: GameAnswerCount | null;
    scoreboardEachQuestion: boolean;
    /** Seconds the reveal stays before the leaderboard comes up by itself (the host's choice). */
    autoLeaderboardSeconds?: number;
    /** Label of the last step's button (default "Show podium"; "Finish game" when results are not shared). */
    podiumLabel?: string;
    /** No question slide after this one: the last step offers "Show podium". */
    isLastQuestion: boolean;
    /** More slides after this one (the last question also offers "Next slide"). */
    hasNextSlide?: boolean;
    avatarImageUrl?: (avatarId: string) => string;
    /** Go to the next slide. */
    onNext: () => void;
    /** Last question: POST /game/podium and show it. */
    onShowPodium?: () => void;
    onError?: (message: string) => void;
    /** Rendered first in every control row (e.g. previous slide). */
    leadingControls?: ReactNode;
}

export interface GameQuestionFlowHandle {
    /** Next game step (End question → … → Next). No-op while counting in or closing. */
    advance(): void;
}

type Step = 'question' | 'reveal' | 'scoreboard';
const BANNER_MS = 1100;
/** A press meant for "Leaderboard in 1" that lands just after the auto switch must not skip the leaderboard. */
const AUTO_SWITCH_GUARD_MS = 1000;
const wait = (ms: number) => new Promise<void>((resolve) => window.setTimeout(resolve, ms));

export const GameQuestionFlow = forwardRef<GameQuestionFlowHandle, GameQuestionFlowProps>(function GameQuestionFlow(
    {
        api,
        themeId,
        question,
        timing,
        serverNow,
        answerCount,
        scoreboardEachQuestion,
        autoLeaderboardSeconds = LEGACY_LEADERBOARD_AUTO_SECONDS,
        podiumLabel = 'Show podium',
        isLastQuestion,
        hasNextSlide,
        avatarImageUrl,
        onNext,
        onShowPodium,
        onError,
        leadingControls,
    },
    ref
) {
    const slideTiming = timing && timing.slideId === question.slideId ? timing : null;
    const [step, setStep] = useState<Step>('question');
    const [closing, setClosing] = useState<GameCloseReason | null>(null);
    const [reveal, setReveal] = useState<GameRevealPayload | null>(null);
    const [instant, setInstant] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const [words, setWords] = useState<GameWordCloudWord[] | null>(null);
    const [wordsLoading, setWordsLoading] = useState(false);
    // Text questions: who wrote what. Hidden until the host asks (the big screen is shared).
    const [typedAnswers, setTypedAnswers] = useState<TypedAnswer[] | null>(null);
    const [namesShown, setNamesShown] = useState(false);
    const alive = useRef(true);
    const started = useRef(false);
    const onErrorRef = useRef(onError);
    onErrorRef.current = onError;

    useEffect(() => {
        alive.current = true;
        return () => {
            alive.current = false;
        };
    }, []);

    const fetchReveal = useCallback(async () => {
        setBusy(true);
        setError(null);
        try {
            const payload = await api.reveal(question.slideId);
            if (!alive.current) return;
            if (payload && payload.slide_id && payload.slide_id !== question.slideId) {
                // The server moved on (another presenter tab): nothing to show here.
                setError('This question is no longer on screen.');
                return;
            }
            setReveal(payload);
            setStep('reveal');
        } catch (e) {
            if (!alive.current) return;
            const message = gameErrorMessage(e, 'Could not show the results. Try again.');
            setError(message);
            onErrorRef.current?.(message);
        } finally {
            if (alive.current) setBusy(false);
        }
    }, [api, question.slideId]);

    /** Close (banner ~1 s) then reveal. banner=false after a refresh. */
    const closeAndReveal = useCallback(
        async (reason: GameCloseReason | null) => {
            if (started.current) return;
            started.current = true;
            const t0 = Date.now();
            if (reason) setClosing(reason);
            else setInstant(true);
            try {
                await api.close(question.slideId);
            } catch (e) {
                // Reveal closes too; only surface real failures there.
                console.warn('[game-show] close failed', gameErrorMessage(e, 'close failed'));
            }
            if (reason) {
                const left = BANNER_MS - (Date.now() - t0);
                if (left > 0) await wait(left);
            }
            if (!alive.current) return;
            await fetchReveal();
        },
        [api, fetchReveal, question.slideId]
    );

    // Refresh / out-of-band: the server already closed or revealed this slide.
    useEffect(() => {
        if (step !== 'question' || started.current) return;
        const phase = slideTiming?.phase;
        if (phase === 'CLOSED' || phase === 'REVEALED') void closeAndReveal(null);
    }, [slideTiming?.phase, step, closeAndReveal]);

    // Word cloud (and the names list) for unscored text answers.
    const textCloud =
        !!reveal && !reveal.scored && !isChoiceQuestion(question) && (reveal.distribution || []).length === 0;
    useEffect(() => {
        if (!reveal || reveal.scored || isChoiceQuestion(question) || (reveal.distribution || []).length > 0) return;
        let cancelled = false;
        setWordsLoading(true);
        api.slideResponses(question.slideId)
            .then((responses) => {
                if (cancelled) return;
                setWords(buildWordCloud(wordCloudAnswers(responses)));
                setTypedAnswers(typedAnswersByParticipant(responses));
            })
            .catch(() => {
                if (cancelled) return;
                setWords([]);
                setTypedAnswers([]);
            })
            .finally(() => {
                if (!cancelled) setWordsLoading(false);
            });
        return () => {
            cancelled = true;
        };
    }, [api, reveal, question]);

    const showScoreboard = scoreboardEachQuestion && !!reveal?.scored && (reveal?.top?.length ?? 0) > 0;

    // Auto leaderboard: counts down on the reveal (the host's seconds), then shows the top 5
    // without a click. "Stay on answer" stops it (e.g. to explain the answer); a resumed
    // reveal does not auto-advance.
    const [held, setHeld] = useState(false);
    const [autoLeft, setAutoLeft] = useState<number | null>(null);
    const autoShownAt = useRef(0);
    const autoMs = Math.max(1, autoLeaderboardSeconds) * 1000;
    useEffect(() => {
        if (step !== 'reveal' || !showScoreboard || instant || held) {
            setAutoLeft(null);
            return undefined;
        }
        const end = Date.now() + autoMs;
        setAutoLeft(Math.ceil(autoMs / 1000));
        const id = window.setInterval(() => {
            const left = end - Date.now();
            if (left <= 0) {
                window.clearInterval(id);
                setAutoLeft(null);
                autoShownAt.current = Date.now();
                setStep('scoreboard');
            } else {
                setAutoLeft(Math.ceil(left / 1000));
            }
        }, 250);
        return () => window.clearInterval(id);
    }, [step, showScoreboard, instant, held, reveal?.slide_id, autoMs]);
    const finish = useCallback(() => {
        if (Date.now() - autoShownAt.current < AUTO_SWITCH_GUARD_MS) return;
        if (isLastQuestion && onShowPodium) onShowPodium();
        else onNext();
    }, [isLastQuestion, onShowPodium, onNext]);

    const advance = useCallback(() => {
        if (error && !busy) {
            if (reveal) return;
            void fetchReveal();
            return;
        }
        if (step === 'question') {
            const openAt = slideTiming?.answerOpenAt;
            const open = typeof openAt === 'number' && serverNow() >= openAt;
            if (open && !closing && !started.current) void closeAndReveal('host');
        } else if (step === 'reveal') {
            if (showScoreboard) setStep('scoreboard');
            else finish();
        } else {
            finish();
        }
    }, [error, busy, reveal, step, slideTiming?.answerOpenAt, serverNow, closing, showScoreboard, finish, fetchReveal, closeAndReveal]);
    useImperativeHandle(ref, () => ({ advance }), [advance]);

    const finalLabel = isLastQuestion && onShowPodium ? podiumLabel : 'Next';
    const finalControls = (
        <>
            {leadingControls}
            {textCloud ? (
                <button
                    type="button"
                    className="gt-btn"
                    aria-pressed={namesShown}
                    onClick={() => setNamesShown((shown) => !shown)}
                >
                    {namesShown ? 'Hide names' : 'Show names'}
                </button>
            ) : null}
            {isLastQuestion && onShowPodium && hasNextSlide ? (
                <button type="button" className="gt-btn" onClick={onNext}>
                    Next slide
                </button>
            ) : null}
            <button type="button" className="gt-btn-primary gs-btn-big" onClick={finish}>
                {finalLabel}
            </button>
        </>
    );

    if (step === 'question' || !reveal) {
        return (
            <>
                <GameQuestionStage
                    themeId={themeId}
                    question={question}
                    answerOpenAt={slideTiming?.answerOpenAt ?? null}
                    serverNow={serverNow}
                    answerCount={answerCount}
                    closing={closing}
                    onClose={(reason) => void closeAndReveal(reason)}
                    leadingControls={leadingControls}
                />
                {error ? (
                    <div className="gs-banner-layer">
                        <div className="gt-surface flex flex-col items-center gap-4 p-6 text-center pointer-events-auto">
                            <p className="gt-heading gs-subtitle">{error}</p>
                            <div className="gs-controls">
                                <button type="button" className="gt-btn-primary" disabled={busy} onClick={() => void fetchReveal()}>
                                    {busy ? 'Trying…' : 'Try again'}
                                </button>
                                {/* Last slide: there is no next slide, so offer the podium instead. */}
                                <button type="button" className="gt-btn" onClick={hasNextSlide === false ? finish : onNext}>
                                    {hasNextSlide === false ? finalLabel : 'Skip to next slide'}
                                </button>
                            </div>
                        </div>
                    </div>
                ) : null}
            </>
        );
    }

    if (step === 'scoreboard') {
        return (
            <GameScoreboard
                themeId={themeId}
                reveal={reveal}
                avatarImageUrl={avatarImageUrl}
                controls={finalControls}
                instant={instant}
            />
        );
    }

    return (
        <GameReveal
            themeId={themeId}
            question={question}
            reveal={reveal}
            wordCloud={words}
            wordCloudLoading={wordsLoading}
            typedAnswers={typedAnswers}
            showNames={textCloud && namesShown}
            avatarImageUrl={avatarImageUrl}
            instant={instant}
            controls={
                showScoreboard ? (
                    <>
                        {leadingControls}
                        {autoLeft != null ? (
                            <button type="button" className="gt-btn" onClick={() => setHeld(true)}>
                                Stay on answer
                            </button>
                        ) : null}
                        <button type="button" className="gt-btn-primary gs-btn-big" onClick={() => setStep('scoreboard')}>
                            {autoLeft != null ? `Leaderboard in ${autoLeft}` : 'Leaderboard'}
                        </button>
                    </>
                ) : (
                    finalControls
                )
            }
        />
    );
});

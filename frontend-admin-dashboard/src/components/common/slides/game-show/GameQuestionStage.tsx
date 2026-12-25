/**
 * One question on the big screen: get-ready 3-2-1 until answer_open_at (server clock), then
 * the question + themed tiles (letter + glyph, never colour alone) + timer ring/bar with big
 * numerals + answered n/N, with question music whose intensity rises in the last 5 s and
 * ticks. Detects "time is up" and "everyone answered" and asks the parent to close
 * (onClose); the parent shows the banner by passing `closing`. Never shows who chose what.
 */
import type { CSSProperties, ReactNode } from 'react';
import { useEffect, useMemo, useRef, useState } from 'react';
import { GameGlyph, optionGlyph, optionLetter, resolveGameTheme } from '../game-theme';
import { isChoiceQuestion, questionKindLabel, splitFirstImage } from './gameShowModel';
import { playGameMoment, setStageIntensity, setStageMusic } from './gameSound';
import { RichText } from './RichText';
import type { GameAnswerCount, GameStageQuestion } from './types';

export type GameCloseReason = 'time' | 'all' | 'host';

export interface GameQuestionStageProps {
    themeId?: string | null;
    question: GameStageQuestion;
    /** Server epoch ms when answers open (from move/start/SSE); null while unknown. */
    answerOpenAt: number | null;
    /** Server clock (ServerClock.now). */
    serverNow: () => number;
    /** Latest game_answer_count (ignored when its slide_id is another slide). */
    answerCount?: GameAnswerCount | null;
    /** Set by the parent once closing started: shows the banner and freezes the timer. */
    closing?: GameCloseReason | null;
    /** Time up / everyone answered / End question clicked. Called once per reason. */
    onClose: (reason: GameCloseReason) => void;
    /** Extra controls at the start of the control row (e.g. previous slide). */
    leadingControls?: ReactNode;
}

const TICK_MS = 100;

function useServerNow(serverNow: () => number, active: boolean): number {
    const [now, setNow] = useState(() => serverNow());
    const fn = useRef(serverNow);
    fn.current = serverNow;
    useEffect(() => {
        if (!active) return undefined;
        setNow(fn.current());
        const id = window.setInterval(() => setNow(fn.current()), TICK_MS);
        return () => window.clearInterval(id);
    }, [active]);
    return now;
}

export function GameQuestionStage({
    themeId,
    question,
    answerOpenAt,
    serverNow,
    answerCount,
    closing = null,
    onClose,
    leadingControls,
}: GameQuestionStageProps) {
    const theme = resolveGameTheme(themeId);
    // Block Party shows the question picture (or spinning shapes) in the middle of the stage
    const midStage = theme.id === 'block_party';
    const stage = useMemo(() => (midStage ? splitFirstImage(question.html) : null), [midStage, question.html]);
    const mediaSrc = stage?.src ?? null;
    const now = useServerNow(serverNow, closing === null);
    const limitMs = question.timeLimitSeconds * 1000;
    const known = answerOpenAt !== null && Number.isFinite(answerOpenAt);
    const msToOpen = known ? (answerOpenAt as number) - now : Infinity;
    const intro = !known || msToOpen > 0;
    const count = known ? Math.min(10, Math.max(1, Math.ceil(msToOpen / 1000))) : null;
    const remainingMs = known && limitMs > 0 ? (answerOpenAt as number) + limitMs - now : Infinity;

    // Freeze the clock display when closing starts.
    const frozen = useRef<number | null>(null);
    if (closing !== null && frozen.current === null) frozen.current = Math.max(0, remainingMs);
    if (closing === null) frozen.current = null;
    const shownRemaining = frozen.current ?? Math.max(0, remainingMs);
    const seconds = Number.isFinite(shownRemaining) ? Math.ceil(shownRemaining / 1000) : null;
    const progress = limitMs > 0 && Number.isFinite(shownRemaining) ? Math.min(1, shownRemaining / limitMs) : 1;
    const urgent = seconds !== null && seconds <= 5;

    const counted = answerCount && answerCount.slide_id === question.slideId ? answerCount : null;
    const answered = counted?.answered ?? 0;
    const players = counted?.players ?? 0;

    // ---- sound: music bed + 3-2-1 + go + last-5 ticks + intensity ----
    useEffect(() => {
        if (closing === null) setStageMusic('question');
    }, [closing]);

    const sawIntro = useRef(false);
    const lastCount = useRef<number | null>(null);
    useEffect(() => {
        if (closing !== null) return;
        if (intro) {
            sawIntro.current = true;
            if (count !== null && count !== lastCount.current && count <= 3) {
                playGameMoment('countdown_tick', { intensity: (3 - count) / 2 });
            }
            lastCount.current = count;
        } else if (sawIntro.current) {
            sawIntro.current = false;
            playGameMoment('go');
        }
    }, [intro, count, closing]);

    const lastTick = useRef<number | null>(null);
    useEffect(() => {
        if (intro || closing !== null || limitMs <= 0 || seconds === null) {
            setStageIntensity(0);
            return;
        }
        // 0.15 → 0.5 over the question, then 0.5 → 1 in the last 5 s (riser + tempo lift).
        const elapsed = Math.min(1, Math.max(0, (limitMs - shownRemaining) / limitMs));
        setStageIntensity(
            shownRemaining <= 5000 ? 0.5 + 0.5 * (1 - shownRemaining / 5000) : 0.15 + 0.35 * elapsed
        );
        if (seconds <= 5 && seconds > 0 && seconds !== lastTick.current) {
            lastTick.current = seconds;
            playGameMoment('last5_tick');
        }
    }, [intro, closing, limitMs, seconds, shownRemaining]);

    useEffect(() => () => setStageIntensity(0), []);

    // Closing stingers.
    useEffect(() => {
        if (closing === 'all') playGameMoment('all_answered');
        else if (closing === 'time' || closing === 'host') playGameMoment('time_up');
    }, [closing]);

    // ---- auto close ----
    const asked = useRef(false);
    useEffect(() => {
        if (closing !== null) {
            asked.current = true;
            return;
        }
        if (asked.current || intro) return;
        if (limitMs > 0 && remainingMs <= 0) {
            asked.current = true;
            onClose('time');
        } else if (players > 0 && answered >= players) {
            asked.current = true;
            onClose('all');
        }
    }, [closing, intro, limitMs, remainingMs, players, answered, onClose]);

    const progressStyle = { '--gt-progress': progress } as CSSProperties;
    const kicker = `Question ${question.questionNumber} of ${question.totalQuestions}`;

    if (intro && closing === null) {
        return (
            <div className="gs-intro" aria-live="polite">
                <span className="gt-chip gs-kicker">{kicker}</span>
                <p className="gt-heading gt-muted gs-subtitle">{theme.copy.getReady}</p>
                <div className="gs-intro-count">
                    {count !== null ? (
                        <span key={count} className="gt-count-big" aria-label={`${count}`}>
                            {count}
                        </span>
                    ) : null}
                </div>
                <RichText html={question.html} className="gt-heading gs-question gs-clamp-3" />
                <span className="gt-chip gs-kicker">{questionKindLabel(question.kind)}</span>
                {leadingControls ? <div className="gs-controls">{leadingControls}</div> : null}
            </div>
        );
    }

    return (
        <>
            <header className="gs-header">
                <span className="gt-chip">{kicker}</span>
                <span className="gt-chip">{questionKindLabel(question.kind)}</span>
            </header>

            <div className={midStage ? 'gs-question-body gs-bp-stage' : 'gs-question-body'}>
                <RichText html={stage ? stage.html : question.html} className="gt-heading gs-question gs-clamp-3" />

                {midStage ? (
                    <div className="gs-media" aria-hidden={mediaSrc ? undefined : true}>
                        {mediaSrc ? (
                            <img src={mediaSrc} alt="" />
                        ) : (
                            <div className="gs-pinwheel">
                                {[0, 1, 2, 3].map((i) => (
                                    <span key={i} className={`gs-pinwheel-shape is-${i}`}>
                                        <GameGlyph glyph={optionGlyph(i)} />
                                    </span>
                                ))}
                            </div>
                        )}
                    </div>
                ) : null}

                <div className="gs-meter">
                    {limitMs > 0 ? (
                        <span
                            className={`gt-timer-ring${urgent ? ' is-urgent' : ''}`}
                            style={progressStyle} // design-lint-ignore (dynamic progress)
                            role="timer"
                            aria-label={`${seconds ?? 0} seconds left`}
                        >
                            {seconds ?? 0}
                        </span>
                    ) : (
                        <span className="gt-chip gs-label">No time limit</span>
                    )}
                    {limitMs > 0 ? (
                        <span
                            className={`gt-timer-bar${urgent ? ' is-urgent' : ''}`}
                            style={progressStyle} // design-lint-ignore (dynamic progress)
                            aria-hidden="true"
                        />
                    ) : (
                        <span className="flex-1" />
                    )}
                    <div className="gs-answered" aria-live="polite">
                        <span className="gt-heading gt-num gs-answered-count">
                            {answered}
                            {players > 0 ? <span className="gt-muted">/{players}</span> : null}
                        </span>
                        <span className="gt-muted gs-label">answered</span>
                    </div>
                </div>

                {isChoiceQuestion(question) ? (
                    <div className={`gs-tiles${question.options.length > 4 ? ' gs-tiles-dense' : ''}`}>
                        {question.options.map((option, i) => (
                            <div key={option.id} className={`gt-tile gt-tile-${i % 6}`}>
                                <span className="gt-tile-glyph">
                                    <GameGlyph glyph={optionGlyph(i)} />
                                </span>
                                <span className="gt-tile-letter">{optionLetter(i)}</span>
                                <RichText html={option.html} className="gt-tile-text gs-clamp-2" />
                            </div>
                        ))}
                    </div>
                ) : (
                    <div className="gt-surface gs-answer-text">
                        <p className="gt-heading gs-subtitle">Answer on your phone</p>
                        <p className="gt-muted gs-label">{questionKindLabel(question.kind)}</p>
                    </div>
                )}
            </div>

            <footer className="gs-controls">
                {leadingControls}
                <button
                    type="button"
                    className="gt-btn gs-btn-big"
                    disabled={closing !== null}
                    onClick={() => onClose('host')}
                >
                    End question
                </button>
            </footer>

            {closing !== null ? (
                <div className="gs-banner-layer" role="status">
                    <span className="gt-surface gt-heading gt-animate-pop-in gs-banner">
                        {closing === 'all' ? theme.copy.allAnswered : theme.copy.timeUp}
                    </span>
                </div>
            ) : null}
        </>
    );
}

/**
 * Reveal on the big screen: distribution bars grow (staggered), then the correct tile(s)
 * glow with ✓ and the others dim; stats strip (% correct, fastest correct). Unscored
 * questions: poll bars without a "correct", or a word cloud for text answers (the host can
 * switch it to who wrote what: names with their answers; tap an answer to read all of it).
 * Kindness: never shows who answered wrong.
 */
import { motion } from 'framer-motion';
import type { ReactNode } from 'react';
import { useEffect, useMemo, useState } from 'react';
import { GameAvatarView, GameGlyph, glyphName, optionGlyph, optionLetter } from '../game-theme';
import { formatSeconds, isChoiceQuestion, stageName } from './gameShowModel';
import { playGameMoment, setStageMusic } from './gameSound';
import { RichText } from './RichText';
import type { TypedAnswer } from '../utils/liveSession';
import type { GameRevealPayload, GameStageQuestion } from './types';

export interface GameWordCloudWord {
    text: string;
    value: number;
}

export interface GameRevealProps {
    /** Accepted for symmetry with the other stage parts; the frame applies the theme. */
    themeId?: string | null;
    question: GameStageQuestion;
    reveal: GameRevealPayload;
    /** Unscored text answers: words (most frequent first). */
    wordCloud?: GameWordCloudWord[] | null;
    wordCloudLoading?: boolean;
    /** Unscored text answers: each participant's latest answer, earliest first. */
    typedAnswers?: TypedAnswer[] | null;
    /** Show the names list instead of the word cloud (the host's choice). */
    showNames?: boolean;
    avatarImageUrl?: (avatarId: string) => string;
    /** Next / Scoreboard / Show podium buttons (from the flow). */
    controls?: ReactNode;
    /** Skip the bar animation and the stingers (e.g. after a refresh). */
    instant?: boolean;
}

const STAGGER_MS = 80;
const BAR_MS = 650;

interface BarRow {
    optionId: string;
    index: number;
    count: number;
    html: string;
}

export function GameReveal({
    question,
    reveal,
    wordCloud,
    wordCloudLoading,
    typedAnswers,
    showNames,
    avatarImageUrl,
    controls,
    instant,
}: GameRevealProps) {
    const [openAnswer, setOpenAnswer] = useState<string | null>(null);
    const correctIds = useMemo(() => new Set(reveal.correct_option_ids || []), [reveal.correct_option_ids]);
    const scored = !!reveal.scored;
    const hasCorrect = scored && correctIds.size > 0;

    const bars: BarRow[] = useMemo(() => {
        const rows: BarRow[] = [];
        const byId = new Map(question.options.map((o, i) => [o.id, { o, i }]));
        (reveal.distribution || []).forEach((d, k) => {
            const hit = byId.get(d.option_id);
            rows.push({
                optionId: d.option_id,
                index: hit ? hit.i : k,
                count: Number(d.count) || 0,
                html: hit ? hit.o.html : '',
            });
        });
        return rows.sort((a, b) => a.index - b.index);
    }, [question.options, reveal.distribution]);
    const maxCount = Math.max(1, ...bars.map((b) => b.count));
    const showBars = bars.length > 0;

    const [glow, setGlow] = useState(!!instant);
    useEffect(() => {
        setStageMusic(null);
        if (instant) {
            setGlow(true);
            return undefined;
        }
        playGameMoment('reveal');
        const delay = showBars ? BAR_MS + STAGGER_MS * bars.length : 400;
        const id = window.setTimeout(() => {
            setGlow(true);
            if (hasCorrect) playGameMoment('correct');
        }, delay);
        return () => window.clearTimeout(id);
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [reveal.slide_id]);

    const answered = reveal.answered_count || 0;
    const pctCorrect = answered > 0 ? Math.round((100 * (reveal.correct_count || 0)) / answered) : 0;
    const kicker = `Question ${reveal.question_number ?? question.questionNumber} of ${reveal.total_questions || question.totalQuestions}`;
    const textAnswers = !isChoiceQuestion(question) && !showBars;

    const tileState = (optionId: string) => {
        if (!glow || !hasCorrect) return '';
        return correctIds.has(optionId) ? ' is-correct' : ' is-dimmed';
    };

    return (
        <div className="gs-reveal">
            <header className="gs-header">
                <span className="gt-chip">{kicker}</span>
                <span className={`gt-chip${scored ? ' is-success' : ''}`}>
                    {scored ? 'Answer' : showBars ? 'Poll results' : 'Answers'}
                </span>
            </header>

            <RichText html={question.html} className="gt-heading gs-question gs-question-sm gs-clamp-2" />

            {showBars ? (
                <>
                    <div className="gs-bars" role="list" aria-label="Answers per option">
                        {bars.map((bar, k) => {
                            const pct = Math.max(0.02, bar.count / maxCount);
                            const isCorrect = hasCorrect && correctIds.has(bar.optionId);
                            const state = glow && hasCorrect ? (isCorrect ? ' is-correct' : ' is-dimmed') : '';
                            const fillStyle = { height: `${Math.round(pct * 100)}%`, originY: 1 };
                            return (
                                <div
                                    key={bar.optionId}
                                    className={`gs-bar${state}`}
                                    role="listitem"
                                    aria-label={`${optionLetter(bar.index)} (${glyphName(optionGlyph(bar.index))}): ${bar.count}${isCorrect && glow ? ', correct' : ''}`}
                                >
                                    <span className="gs-bar-count gt-num">{bar.count}</span>
                                    <div className="gs-bar-track">
                                        <motion.div
                                            className={`gs-bar-fill gs-fill-${bar.index % 6}`}
                                            style={fillStyle} // design-lint-ignore (dynamic bar height)
                                            initial={instant ? false : { scaleY: 0 }}
                                            animate={{ scaleY: 1 }}
                                            transition={{ duration: BAR_MS / 1000, delay: (k * STAGGER_MS) / 1000, ease: [0.2, 0.8, 0.2, 1] }}
                                        />
                                    </div>
                                    <span className={`gs-bar-key gs-fill-${bar.index % 6}`}>
                                        <GameGlyph glyph={optionGlyph(bar.index)} />
                                        {optionLetter(bar.index)}
                                        {isCorrect && glow ? <span aria-hidden="true">✓</span> : null}
                                    </span>
                                </div>
                            );
                        })}
                    </div>

                    <div className="gs-tiles gs-tiles-compact">
                        {bars.map((bar) => (
                            <div key={bar.optionId} className={`gt-tile gt-tile-${bar.index % 6}${tileState(bar.optionId)}`}>
                                <span className="gt-tile-glyph">
                                    <GameGlyph glyph={optionGlyph(bar.index)} />
                                </span>
                                <span className="gt-tile-letter">{optionLetter(bar.index)}</span>
                                <RichText html={bar.html} className="gt-tile-text gs-clamp-2" />
                                {glow && hasCorrect && correctIds.has(bar.optionId) ? (
                                    <span className="gt-tile-status">✓ Correct</span>
                                ) : null}
                            </div>
                        ))}
                    </div>
                </>
            ) : textAnswers && !scored && showNames ? (
                <div className="gs-answer-list" role="list" aria-label="Answers with names">
                    {wordCloudLoading ? (
                        <span className="gt-muted gs-subtitle">Gathering answers…</span>
                    ) : typedAnswers && typedAnswers.length > 0 ? (
                        typedAnswers.map((answer) => {
                            const open = openAnswer === answer.username;
                            return (
                                <div key={answer.username} role="listitem">
                                    <button
                                        type="button"
                                        className={`gt-surface gs-answer-card${open ? ' is-open' : ''}`}
                                        aria-expanded={open}
                                        onClick={() => setOpenAnswer(open ? null : answer.username)}
                                    >
                                        <span className="gt-heading gs-answer-name">{stageName(answer.username)}</span>
                                        <span className="gs-answer-body">{answer.text}</span>
                                    </button>
                                </div>
                            );
                        })
                    ) : (
                        <span className="gt-muted gs-subtitle">No answers to show.</span>
                    )}
                </div>
            ) : textAnswers && !scored ? (
                <div className="gs-cloud" aria-label="Answers">
                    {wordCloudLoading ? (
                        <span className="gt-muted gs-subtitle">Gathering answers…</span>
                    ) : wordCloud && wordCloud.length > 0 ? (
                        wordCloud.map((w, i) => {
                            const max = wordCloud[0]?.value || 1;
                            const bucket = Math.min(5, Math.max(1, Math.ceil((w.value / max) * 5)));
                            return (
                                <motion.span
                                    key={w.text}
                                    className={`gt-chip gs-word gs-word-${bucket}${i === 0 ? ' is-accent' : ''}`}
                                    initial={instant ? false : { opacity: 0, scale: 0.6 }}
                                    animate={{ opacity: 1, scale: 1 }}
                                    transition={{ delay: Math.min(1.2, i * 0.04) }}
                                >
                                    {w.text}
                                </motion.span>
                            );
                        })
                    ) : (
                        <span className="gt-muted gs-subtitle">No answers to show.</span>
                    )}
                </div>
            ) : (
                <div className="gs-question-body">
                    <div className="gt-surface gs-answer-text">
                        {scored ? (
                            <>
                                {glow && reveal.correct_answer_text ? (
                                    <span className="gt-heading gs-question gs-question-sm">
                                        ✓ Answer: {reveal.correct_answer_text}
                                    </span>
                                ) : null}
                                <span className="gt-heading gt-num gt-accent gs-answered-count">{pctCorrect}%</span>
                                <span className="gs-subtitle">answered correctly</span>
                            </>
                        ) : (
                            <span className="gs-subtitle">{answered} answers</span>
                        )}
                    </div>
                </div>
            )}

            <motion.div
                className="gs-stats"
                initial={instant ? false : { opacity: 0, y: 12 }}
                animate={glow ? { opacity: 1, y: 0 } : { opacity: 0, y: 12 }}
                transition={{ duration: 0.35 }}
            >
                {scored ? (
                    <span className="gt-surface gs-stat">
                        <span className="gt-heading gt-num gt-accent">{pctCorrect}%</span>
                        <span>correct</span>
                    </span>
                ) : null}
                <span className="gt-surface gs-stat">
                    <span className="gt-heading gt-num">{answered}</span>
                    <span className="gt-muted">of {reveal.total_players || answered} answered</span>
                </span>
                {scored && reveal.fastest_correct ? (
                    <span className="gt-surface gs-stat">
                        <span aria-hidden="true">⚡</span>
                        <span className="gt-muted">Fastest</span>
                        <GameAvatarView avatar={reveal.fastest_correct.avatar} size="sm" imageUrl={avatarImageUrl} />
                        <span className="gt-heading">{stageName(reveal.fastest_correct.name)}</span>
                        <span className="gt-num">{formatSeconds(reveal.fastest_correct.time_ms)}</span>
                    </span>
                ) : null}
            </motion.div>

            {controls ? <footer className="gs-controls">{controls}</footer> : null}
        </div>
    );
}

// src/components/game/GameResultView.tsx
// Per-question result card (QUESTION_RESULT): ✓ / partial / ✗ + answer / ⏱ / unscored, points with
// streak bonus, streak label, total and the rank line with the rival just above (or below when 1st).
import React, { useEffect } from 'react';
import { haptic } from '@/game-theme';
import type { GameQuestionResultEvent, Option } from '@/types';
import { claimCelebration, formatPoints, isStreakMilestone, ordinal, type GameQuestionKind, type LockedAnswer } from '@/lib/gameShow';
import { useGameShow } from './GameShowContext';
import { MiniTile } from './GameTiles';

interface GameResultViewProps {
    result: GameQuestionResultEvent;
    celebrationKey: string;
    kind: GameQuestionKind;
    options: Option[];
    optionTexts: string[];
    mine: LockedAnswer | null;
}

export const RankLine: React.FC<{ result: Pick<GameQuestionResultEvent, 'rank' | 'total_players' | 'rank_change' | 'ahead' | 'behind'> }> = ({ result }) => {
    const { rank, total_players: total, ahead, behind } = result;
    const change = result.rank_change ?? 0;
    if (rank == null || total == null) return null; // ranks not shared in this session
    let rival: string | null = null;
    if (ahead) rival = ahead.gap > 0 ? `${formatPoints(ahead.gap)} behind ${ahead.name}` : `tied with ${ahead.name}`;
    else if (behind) rival = behind.gap > 0 ? `${formatPoints(behind.gap)} ahead of ${behind.name}` : `tied with ${behind.name}`;
    return (
        <p className="gs-rank">
            <span>{`${ordinal(rank)} of ${total}`}</span>
            {change > 0 ? (
                <>
                    {' · '}
                    <span className="gs-delta-up" aria-label={`up ${change} ${change === 1 ? 'place' : 'places'}`}>
                        ↑{change}
                    </span>
                </>
            ) : change < 0 ? (
                <>
                    {' · '}
                    <span className="gs-delta-down" aria-label={`down ${-change} ${change === -1 ? 'place' : 'places'}`}>
                        ↓{-change}
                    </span>
                </>
            ) : null}
            {rival ? <span>{` · ${rival}`}</span> : null}
        </p>
    );
};

const BADGE: Record<GameQuestionResultEvent['result'], { icon: string; cls: string }> = {
    CORRECT: { icon: '✓', cls: 'is-success' },
    PARTIAL: { icon: '◐', cls: 'is-accent' },
    WRONG: { icon: '✗', cls: 'is-danger' },
    NO_ANSWER: { icon: '⏱', cls: '' },
    UNSCORED: { icon: '💬', cls: '' },
    ANSWERED: { icon: '✓', cls: '' },
};

export const GameResultView: React.FC<GameResultViewProps> = ({ result, celebrationKey, kind, options, optionTexts, mine }) => {
    const { theme, play, celebrate, announce } = useGameShow();
    const copy = theme.copy;
    const kindOfResult = BADGE[result.result] ? result.result : 'UNSCORED';
    const scored = kindOfResult !== 'UNSCORED' && kindOfResult !== 'ANSWERED';
    // The server marks unscored questions UNSCORED for every player, answered or not: without an
    // answer from this phone, don't say "Thanks! Your response is on the screen."
    const unansweredUnscored = kindOfResult === 'UNSCORED' && !mine;
    const badge = unansweredUnscored ? BADGE.NO_ANSWER : BADGE[kindOfResult];
    const streakLabel = kindOfResult === 'CORRECT' ? copy.streakLabel(result.streak) : null;

    // Sting + haptic + confetti once per result (a reconnect re-send or a refresh doesn't replay it)
    useEffect(() => {
        if (!claimCelebration(`res:${celebrationKey}`)) return;
        const timers: number[] = [];
        if (kindOfResult === 'CORRECT' || kindOfResult === 'PARTIAL') {
            play('correct');
            haptic('correct');
        } else if (kindOfResult === 'WRONG') {
            play('wrong');
            haptic('wrong');
        } else if (kindOfResult === 'NO_ANSWER') {
            play('no_answer');
            haptic('wrong');
        }
        if (kindOfResult === 'CORRECT' && result.streak >= 2) {
            timers.push(window.setTimeout(() => play('streak', { intensity: result.streak }), 650));
            if (isStreakMilestone(result.streak)) celebrate();
        }
        if ((result.rank_change ?? 0) > 0) timers.push(window.setTimeout(() => play('rank_up'), 1300));
        return () => timers.forEach((t) => window.clearTimeout(t));
        // one-shot per result
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [celebrationKey]);

    const heading =
        kindOfResult === 'CORRECT'
            ? copy.correct
            : kindOfResult === 'PARTIAL'
              ? copy.partial
              : kindOfResult === 'WRONG'
                ? copy.wrong
                : kindOfResult === 'NO_ANSWER' || unansweredUnscored
                  ? copy.noAnswer
                  : copy.unscored;
    const resultWord =
        kindOfResult === 'CORRECT'
            ? 'Correct'
            : kindOfResult === 'PARTIAL'
              ? 'Partly correct'
              : kindOfResult === 'WRONG'
                ? 'Not correct'
                : kindOfResult === 'NO_ANSWER' || unansweredUnscored
                  ? 'No answer'
                  : 'Answer received';

    useEffect(() => {
        const parts = [resultWord];
        if (scored) parts.push(result.points > 0 ? `plus ${result.points} points` : 'no points this round');
        if ((scored || (result.total_score ?? 0) > 0) && result.rank != null && result.total_players != null) {
            parts.push(`${ordinal(result.rank)} of ${result.total_players}`);
        }
        announce(parts.join('. '));
        // once per result
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [celebrationKey]);

    // "Phones show right / wrong" is off: only whether the answer was saved (no result, points or rank)
    if (result.results_hidden || result.result === 'ANSWERED') {
        const saved = result.result === 'ANSWERED' || (!!mine && result.result !== 'NO_ANSWER');
        return (
            <div className="gt-surface gs-card gs-stack gt-animate-rise">
                <span className="gs-badge" aria-hidden="true">
                    {saved ? '✓' : '⏱'}
                </span>
                <h2 className="gt-heading gs-title">{saved ? 'Answer saved' : copy.noAnswer}</h2>
                <p className="gs-text gt-muted">{saved ? 'Your host will share the results.' : 'No answer this time.'}</p>
                <p className="gs-small gt-muted">Waiting for the next question…</p>
            </div>
        );
    }

    const isMcq = kind === 'MCQS' || kind === 'MCQM';
    const correctIds = result.correct_option_ids ?? [];
    const showAnswer = scored && kindOfResult !== 'CORRECT';
    const myIds = mine?.optionIds ?? [];
    const correctTiles = isMcq ? options.map((o, i) => ({ o, i })).filter(({ o }) => correctIds.includes(o.id)) : [];
    const wrongPicks =
        isMcq && kindOfResult !== 'CORRECT' ? options.map((o, i) => ({ o, i })).filter(({ o }) => myIds.includes(o.id) && !correctIds.includes(o.id)) : [];
    const showRank = scored || (result.total_score ?? 0) > 0;

    return (
        <div className="gt-surface gs-card gs-stack gt-animate-rise">
            <span className={`gs-badge ${badge.cls}`} aria-hidden="true">
                {badge.icon}
            </span>
            <h2 className="gt-heading gs-title">
                <span className="sr-only">{resultWord}. </span>
                {heading}
            </h2>

            {scored ? (
                result.points > 0 ? (
                    <>
                        <p className="gs-points" aria-label={`plus ${result.points} points`}>
                            +{formatPoints(result.points)}
                        </p>
                        {result.streak_bonus > 0 ? (
                            <p className="gs-small gt-muted">
                                {formatPoints(result.base_points)} + {formatPoints(result.streak_bonus)} streak bonus
                            </p>
                        ) : null}
                    </>
                ) : (
                    <p className="gs-text gt-muted">No points this round</p>
                )
            ) : unansweredUnscored ? (
                <p className="gs-text gt-muted">This one wasn't scored.</p>
            ) : (
                <p className="gs-text">Thanks! Your response is on the screen.</p>
            )}

            {streakLabel ? <span className="gt-chip is-accent">{streakLabel}</span> : null}

            {showAnswer && correctTiles.length > 0 ? (
                <div className="gs-wide gs-stack gs-stretch">
                    <p className="gs-small gt-muted">{correctTiles.length > 1 ? 'Correct answers' : 'Correct answer'}</p>
                    <div className="gs-tiles is-compact" role="list">
                        {correctTiles.map(({ o, i }) => (
                            <MiniTile key={o.id} index={i} option={o} text={optionTexts[i] ?? ''} stateClass="is-correct" status="✓ Correct" srPrefix="Correct" />
                        ))}
                        {wrongPicks.map(({ o, i }) => (
                            <MiniTile key={o.id} index={i} option={o} text={optionTexts[i] ?? ''} stateClass="is-wrong" status="✗ Your pick" srPrefix="Your pick" />
                        ))}
                    </div>
                </div>
            ) : null}
            {showAnswer && !isMcq && result.correct_answer_text ? (
                <p className="gs-text">
                    Answer: <strong>{result.correct_answer_text}</strong>
                </p>
            ) : null}

            {showRank ? (
                <>
                    <hr className="gs-divider" />
                    <p className="gs-text">
                        Total <strong className="gt-num">{formatPoints(result.total_score ?? 0)}</strong>
                    </p>
                    <RankLine result={result} />
                </>
            ) : null}
            <p className="gs-small gt-muted">Waiting for the next question…</p>
        </div>
    );
};

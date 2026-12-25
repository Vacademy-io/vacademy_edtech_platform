/**
 * Scoreboard after a reveal: top 5, first in the order before this question, then animated
 * into the new order (framer-motion layout) with +points chips, rank arrows and 🔥 streak
 * badges; callouts ("N players on a 3+ streak", biggest climb).
 */
import { Timer } from '@phosphor-icons/react';
import { AnimatePresence, motion } from 'framer-motion';
import type { ReactNode } from 'react';
import { useEffect, useMemo, useState } from 'react';
import { GameAvatarView, resolveGameTheme } from '../game-theme';
import { formatScore, formatSeconds, stageName } from './gameShowModel';
import { playGameMoment, setStageMusic } from './gameSound';
import type { GameRevealPayload, GameRevealRow } from './types';

export interface GameScoreboardProps {
    themeId?: string | null;
    reveal: GameRevealPayload;
    avatarImageUrl?: (avatarId: string) => string;
    controls?: ReactNode;
    /** Skip the reorder animation and the stingers. */
    instant?: boolean;
}

const REORDER_DELAY_MS = 900;

function deltaLabel(change: number): string {
    if (change > 0) return `↑${change}`;
    if (change < 0) return `↓${-change}`;
    return '–';
}

export function GameScoreboard({ themeId, reveal, avatarImageUrl, controls, instant }: GameScoreboardProps) {
    const theme = resolveGameTheme(themeId);
    const [after, setAfter] = useState(!!instant);
    const top = reveal.top || [];

    useEffect(() => {
        setStageMusic(null);
        if (instant) return undefined;
        playGameMoment('scoreboard');
        const timers: number[] = [];
        timers.push(
            window.setTimeout(() => {
                setAfter(true);
                if (reveal.biggest_climb && reveal.biggest_climb.places > 0) playGameMoment('rank_up');
            }, REORDER_DELAY_MS)
        );
        if (reveal.streak_3_plus_count > 0) {
            timers.push(window.setTimeout(() => playGameMoment('streak', { intensity: 3 }), REORDER_DELAY_MS + 700));
        }
        return () => timers.forEach((t) => window.clearTimeout(t));
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [reveal.slide_id]);

    /** Rows in display order: before = previous rank / previous score. */
    const rows = useMemo(() => {
        const list = top.map((r: GameRevealRow) => ({
            row: r,
            prevRank: r.rank + (r.rank_change || 0),
            prevScore: Math.max(0, (r.score || 0) - (r.points || 0)),
        }));
        return after
            ? [...list].sort((a, b) => a.row.rank - b.row.rank)
            : [...list].sort((a, b) => a.prevRank - b.prevRank || b.prevScore - a.prevScore);
    }, [top, after]);

    const callouts: string[] = [];
    if (reveal.streak_3_plus_count > 0) {
        callouts.push(
            `🔥 ${reveal.streak_3_plus_count} ${reveal.streak_3_plus_count === 1 ? 'person is' : 'people are'} on a 3+ streak`
        );
    }
    if (reveal.biggest_climb && reveal.biggest_climb.places > 0) {
        const n = reveal.biggest_climb.places;
        callouts.push(`🚀 ${stageName(reveal.biggest_climb.name)} climbed ${n} ${n === 1 ? 'place' : 'places'}`);
    }

    return (
        <div className="gs-reveal">
            <header className="gs-header">
                <span className="gt-chip">
                    Question {reveal.question_number ?? '–'} of {reveal.total_questions}
                </span>
                <span className="gt-chip">{reveal.total_players} {reveal.total_players === 1 ? 'participant' : 'participants'}</span>
            </header>
            <h2 className="gt-heading gt-accent gs-title text-center">{theme.copy.scoreboardTitle}</h2>

            {rows.length === 0 ? (
                <p className="gt-muted gs-subtitle text-center">No scores yet.</p>
            ) : (
                <ol className="gs-board" aria-label={theme.copy.scoreboardTitle}>
                    <AnimatePresence initial={false}>
                        {rows.map(({ row, prevRank, prevScore }) => {
                            const rank = after ? row.rank : prevRank;
                            const streak = after ? theme.copy.streakLabel(row.streak) : null;
                            return (
                                <motion.li
                                    key={row.name}
                                    layout
                                    className="list-none"
                                    transition={{ type: 'spring', stiffness: 260, damping: 28 }}
                                >
                                    <div className="gt-row" data-rank={rank}>
                                        <span className="gt-row-rank">{rank}</span>
                                        <GameAvatarView avatar={row.avatar} size="md" imageUrl={avatarImageUrl} />
                                        <span className="gt-row-name">{stageName(row.name)}</span>
                                        {streak ? <span className="gt-chip is-accent">{streak}</span> : null}
                                        {after && row.points > 0 ? (
                                            <motion.span
                                                className="gt-chip is-success gt-num"
                                                initial={instant ? false : { opacity: 0, scale: 0.6 }}
                                                animate={{ opacity: 1, scale: 1 }}
                                            >
                                                +{formatScore(row.points)}
                                            </motion.span>
                                        ) : null}
                                        {typeof row.time_ms === 'number' ? (
                                            <span className="gt-chip gt-num" aria-label={`Answered in ${formatSeconds(row.time_ms)}`}>
                                                <Timer weight="bold" aria-hidden="true" />
                                                {formatSeconds(row.time_ms)}
                                            </span>
                                        ) : row.result === 'NO_ANSWER' ? (
                                            <span className="gt-row-meta">No answer</span>
                                        ) : null}
                                        {after ? (
                                            <span
                                                className={`gt-row-delta${row.rank_change > 0 ? ' is-up' : row.rank_change < 0 ? ' is-down' : ''}`}
                                                aria-label={
                                                    row.rank_change > 0
                                                        ? `up ${row.rank_change}`
                                                        : row.rank_change < 0
                                                          ? `down ${-row.rank_change}`
                                                          : 'no change'
                                                }
                                            >
                                                {deltaLabel(row.rank_change)}
                                            </span>
                                        ) : null}
                                        <span className="gt-row-score">{formatScore(after ? row.score : prevScore)}</span>
                                    </div>
                                </motion.li>
                            );
                        })}
                    </AnimatePresence>
                </ol>
            )}

            {callouts.length > 0 ? (
                <motion.div
                    className="gs-callouts"
                    initial={instant ? false : { opacity: 0, y: 10 }}
                    animate={after ? { opacity: 1, y: 0 } : { opacity: 0, y: 10 }}
                    transition={{ duration: 0.35, delay: instant ? 0 : 0.4 }}
                >
                    {callouts.map((c) => (
                        <span key={c} className="gt-chip">
                            {c}
                        </span>
                    ))}
                </motion.div>
            ) : null}

            {controls ? <footer className="gs-controls">{controls}</footer> : null}
        </div>
    );
}

/**
 * Final podium: 3rd → 2nd → 1st, each after a drum roll (podium_roll) with its hit
 * (podium_hit_3/2/1), confetti on 1st, podium music after; then the full table with paging
 * and class stats, and the End session button. Players with 0 points never take a podium
 * step. advance() (Space / →) skips to the next beat.
 */
import { motion } from 'framer-motion';
import { forwardRef, useCallback, useEffect, useImperativeHandle, useMemo, useRef, useState } from 'react';
import { GameAvatarView, GameConfetti, resolveGameTheme, usePrefersReducedMotion } from '../game-theme';
import { formatScore, stageName } from './gameShowModel';
import { playGameMoment, setStageMusic } from './gameSound';
import type { GamePodiumEntry, GamePodiumPayload } from './types';

export interface GamePodiumProps {
    themeId?: string | null;
    podium: GamePodiumPayload;
    avatarImageUrl?: (avatarId: string) => string;
    onEndSession: () => void;
    isEnding?: boolean;
    endLabel?: string;
    /** Rows per page in the full table. */
    pageSize?: number;
    /** Start on the full table (e.g. after a refresh). */
    startWithTable?: boolean;
    /** Show the finished podium at once (no drum rolls). */
    skipSequence?: boolean;
}

export interface GamePodiumHandle {
    /** Next beat: skip the reveal sequence, open the table, next page. */
    advance(): void;
}

type Beat = { kind: 'roll' | 'hit'; slot: number } | { kind: 'done' };

const ROLL_MS = 2000;
const ROLL_FIRST_MS = 2600;
const HOLD_MS = 1300;
const MEDAL = ['gt-medal-gold', 'gt-medal-silver', 'gt-medal-bronze'];

const GamePodiumRanked = forwardRef<GamePodiumHandle, GamePodiumProps>(function GamePodiumRanked(
    {
        themeId,
        podium,
        avatarImageUrl,
        onEndSession,
        isEnding,
        endLabel = 'End session',
        pageSize = 8,
        startWithTable,
        skipSequence,
    },
    ref
) {
    const theme = resolveGameTheme(themeId);
    const prefersReduced = usePrefersReducedMotion();
    const reduced = prefersReduced || theme.reducedMotionByDefault;
    const entries = podium.entries || [];
    /** Up to three winners with points: index 0 = first place. */
    const winners = useMemo(() => entries.filter((e) => (e.score || 0) > 0).slice(0, 3), [entries]);
    /** Reveal order: third, second, first (only the ones that exist). */
    const order = useMemo(() => [2, 1, 0].filter((i) => i < winners.length), [winners.length]);

    const [step, setStep] = useState(startWithTable || skipSequence || order.length === 0 ? order.length * 2 : 0);
    const [view, setView] = useState<'podium' | 'table'>(startWithTable || order.length === 0 ? 'table' : 'podium');
    const [page, setPage] = useState(0);
    const [fire, setFire] = useState(0);
    const timer = useRef<number | undefined>(undefined);

    const beat: Beat = step < order.length * 2
        ? { kind: step % 2 === 0 ? 'roll' : 'hit', slot: order[Math.floor(step / 2)] as number }
        : { kind: 'done' };
    const revealed = new Set<number>();
    for (let s = 0; s < Math.min(step, order.length * 2); s += 1) {
        if (s % 2 === 1) revealed.add(order[Math.floor(s / 2)] as number);
    }
    if (beat.kind === 'hit') revealed.add(beat.slot);

    // Sounds + timing per beat.
    useEffect(() => {
        if (view !== 'podium') return undefined;
        window.clearTimeout(timer.current);
        if (beat.kind === 'roll') {
            setStageMusic(null);
            playGameMoment('podium_roll');
            timer.current = window.setTimeout(() => setStep((s) => s + 1), beat.slot === 0 ? ROLL_FIRST_MS : ROLL_MS);
        } else if (beat.kind === 'hit') {
            const place = beat.slot + 1;
            playGameMoment(place === 1 ? 'podium_hit_1' : place === 2 ? 'podium_hit_2' : 'podium_hit_3');
            if (place === 1) {
                setFire((f) => f + 1);
                setStageMusic('podium');
            }
            timer.current = window.setTimeout(() => setStep((s) => s + 1), HOLD_MS);
        } else {
            setStageMusic('podium');
        }
        return () => window.clearTimeout(timer.current);
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [step, view]);

    useEffect(() => () => setStageMusic(null), []);

    const pages = Math.max(1, Math.ceil(entries.length / pageSize));
    const advance = useCallback(() => {
        if (view === 'podium') {
            if (step < order.length * 2) {
                window.clearTimeout(timer.current);
                setStep(order.length * 2);
                if (winners.length > 0 && !(beat.kind === 'hit' && beat.slot === 0)) setFire((f) => f + 1);
                setStageMusic('podium');
            } else {
                setView('table');
            }
        } else if (page < pages - 1) {
            setPage((p) => p + 1);
        }
    }, [view, step, order.length, page, pages, beat, winners.length]);
    useImperativeHandle(ref, () => ({ advance }), [advance]);

    const line =
        beat.kind === 'roll'
            ? theme.copy.podiumPlaces[beat.slot === 2 ? 0 : beat.slot === 1 ? 1 : 2]
            : beat.kind === 'hit'
              ? `${stageName(winners[beat.slot]?.name)}!`
              : theme.copy.podiumTitle;

    // Visual order: 2nd, 1st, 3rd.
    const visual = [1, 0, 2].filter((i) => i < winners.length);

    const slot = (i: number) => {
        const e: GamePodiumEntry | undefined = winners[i];
        if (!e) return null;
        const shown = revealed.has(i);
        const place = (i + 1) as 1 | 2 | 3;
        return (
            <div key={i} className={`gt-podium-slot${shown ? '' : ' gs-podium-hidden'}`} aria-hidden={!shown}>
                {shown ? (
                    <motion.div
                        className="flex flex-col items-center gap-2"
                        initial={skipSequence || startWithTable ? false : { opacity: 0, y: 24, scale: 0.8 }}
                        animate={{ opacity: 1, y: 0, scale: 1 }}
                        transition={{ type: 'spring', stiffness: 300, damping: 18 }}
                    >
                        <GameAvatarView avatar={e.avatar} size="xl" imageUrl={avatarImageUrl} />
                        <span className="gt-podium-name gt-heading">{stageName(e.name)}</span>
                        <span className="gt-num">{formatScore(e.score)}</span>
                    </motion.div>
                ) : (
                    <div className="flex flex-col items-center gap-2">
                        <GameAvatarView avatar={null} size="xl" />
                        <span className="gt-podium-name">…</span>
                        <span>0</span>
                    </div>
                )}
                {/* Remount on reveal so the step rises then (not while hidden). */}
                <div key={shown ? 'shown' : 'hidden'} className={`gt-podium-step gt-podium-${place}`}>
                    <span className={`gt-medal ${MEDAL[i]}`}>{e.rank}</span>
                </div>
            </div>
        );
    };

    const pageRows = entries.slice(page * pageSize, page * pageSize + pageSize);

    return (
        <div className="gs-reveal">
            <GameConfetti themeId={theme.id} fire={fire} reducedMotion={reduced} />
            {view === 'podium' ? (
                <div className="gs-podium-stage">
                    <p key={line} className="gt-heading gt-accent gs-podium-line gt-animate-pop-in" aria-live="polite">
                        {line}
                    </p>
                    <div className="gt-podium">{visual.map(slot)}</div>
                </div>
            ) : (
                <>
                    <header className="gs-header">
                        <h2 className="gt-heading gt-accent gs-title">Final results</h2>
                        <div className="flex flex-wrap gap-2">
                            <span className="gt-chip">{podium.players} {podium.players === 1 ? 'participant' : 'participants'}</span>
                            <span className="gt-chip">{podium.questions} questions</span>
                            <span className="gt-chip">{podium.average_accuracy}% average accuracy</span>
                        </div>
                    </header>
                    {entries.length === 0 ? (
                        <p className="gt-muted gs-subtitle text-center">Nobody played this time.</p>
                    ) : (
                        <ol className="gs-table" aria-label="Final results">
                            {pageRows.map((e) => (
                                <li key={e.name} className="list-none">
                                    <div className="gt-row" data-rank={e.rank}>
                                        <span className="gt-row-rank">{e.rank}</span>
                                        <GameAvatarView avatar={e.avatar} size="md" imageUrl={avatarImageUrl} />
                                        <span className="gt-row-name">{stageName(e.name)}</span>
                                        {e.best_streak >= 2 ? <span className="gt-row-meta">🔥 {e.best_streak}</span> : null}
                                        <span className="gt-row-meta gs-table-cell">{e.accuracy}% accuracy</span>
                                        <span className="gt-row-score gs-table-cell">{formatScore(e.score)}</span>
                                    </div>
                                </li>
                            ))}
                        </ol>
                    )}
                </>
            )}

            <footer className="gs-controls">
                {view === 'podium' ? (
                    <button type="button" className="gt-btn" onClick={advance}>
                        {beat.kind === 'done' ? 'Full results' : 'Skip'}
                    </button>
                ) : (
                    <>
                        {winners.length > 0 ? (
                            <button type="button" className="gt-btn" onClick={() => setView('podium')}>
                                Podium
                            </button>
                        ) : null}
                        {pages > 1 ? (
                            <>
                                <button type="button" className="gt-btn" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>
                                    Previous
                                </button>
                                <span className="gt-muted gs-hint">
                                    Page {page + 1} of {pages}
                                </span>
                                <button
                                    type="button"
                                    className="gt-btn"
                                    disabled={page >= pages - 1}
                                    onClick={() => setPage((p) => p + 1)}
                                >
                                    Next
                                </button>
                            </>
                        ) : null}
                    </>
                )}
                <button type="button" className="gt-btn-primary gs-btn-big" onClick={onEndSession} disabled={isEnding}>
                    {isEnding ? 'Ending…' : endLabel}
                </button>
            </footer>
            {view === 'podium' && beat.kind === 'done' && winners[0] ? (
                <p className="gt-muted gs-hint text-center">
                    {stageName(winners[0].name)} wins with {formatScore(winners[0].score)} points
                </p>
            ) : null}
        </div>
    );
});

/**
 * "Leaderboard at the end: Do not show": no podium and no names on the big screen, just a
 * class wrap-up (players, questions, average accuracy) and End session. Phones get their own
 * score card without a rank.
 */
const GameWrapUp = forwardRef<GamePodiumHandle, GamePodiumProps>(function GameWrapUp(
    { themeId, podium, onEndSession, isEnding, endLabel = 'End session' },
    ref
) {
    const theme = resolveGameTheme(themeId);
    useEffect(() => {
        playGameMoment('scoreboard');
        setStageMusic('podium');
        return () => setStageMusic(null);
    }, []);
    useImperativeHandle(ref, () => ({ advance: () => undefined }), []);
    return (
        <div className="gs-reveal">
            <header className="gs-header">
                <span className="gt-chip">{theme.name}</span>
            </header>
            <div className="flex flex-1 flex-col items-center justify-center gap-8">
                <h2 className="gt-heading gt-accent gs-title text-center">That&apos;s a wrap!</h2>
                <div className="gs-controls">
                    <span className="gt-chip">{podium.players} {podium.players === 1 ? 'participant' : 'participants'}</span>
                    <span className="gt-chip">{podium.questions} questions</span>
                    <span className="gt-chip is-accent">{podium.average_accuracy}% average accuracy</span>
                </div>
                <p className="gt-muted gs-subtitle text-center">Everyone can see their own score on their phone.</p>
                <footer className="gs-controls">
                    <button type="button" className="gt-btn-primary gs-btn-big" onClick={onEndSession} disabled={isEnding}>
                        {isEnding ? 'Ending…' : endLabel}
                    </button>
                </footer>
            </div>
        </div>
    );
});

/** Final screen: the ranked podium, or a wrap-up without names when the host chose not to share results. */
export const GamePodium = forwardRef<GamePodiumHandle, GamePodiumProps>(function GamePodium(props, ref) {
    return props.podium.ranks_shared === false ? <GameWrapUp ref={ref} {...props} /> : <GamePodiumRanked ref={ref} {...props} />;
});

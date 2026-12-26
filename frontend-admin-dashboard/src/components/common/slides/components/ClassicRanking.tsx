/**
 * Classic live session, "leaderboard after every question" (classicRankingSeconds): when a
 * question's time is up, a short countdown ("Ranking in 5", with Stay), then the overall
 * ranking so far covers the slide: top 10, rank moves and points gained since the last
 * ranking. Big screen only; phones are unchanged.
 *
 * Shared by the web presenter (ResponseOverlay) and the classroom panel
 * (PanelResponseOverlay): each passes its own fetch of GET engage/admin/{sessionId}/leaderboard.
 * Render the board before the host's response bar so the bar stays on top of it.
 */
import { useCallback, useEffect, useRef, useState } from 'react';
import { ArrowDown, ArrowUp, Crown, Medal, Trophy, X } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';

/** LeaderboardEntryDto: the fields shown here. */
export interface ClassicRankingEntry {
    rank: number;
    username: string;
    total_score: number;
    correct_count?: number | null;
}

const TOP = 10;

// ------------------------------------------------------------------ auto open ---

type Phase = 'idle' | 'counting' | 'held' | 'open' | 'closed';

export interface ClassicAutoRanking {
    /** Seconds left before the ranking opens by itself; null when not counting. */
    countdown: number | null;
    open: boolean;
    /** Time is up on a session with the ranking on: the host can open it. */
    available: boolean;
    show: () => void;
    hold: () => void;
    close: () => void;
}

/**
 * seconds: classicRankingSeconds(session), null = off. timeUp: this question's timer ended.
 * Opens by itself only after this screen saw the timer running, so a refresh after time's up
 * offers the Ranking button instead of jumping to it.
 */
export function useClassicAutoRanking({
    seconds,
    timeUp,
    slideId,
}: {
    seconds: number | null | undefined;
    timeUp: boolean;
    slideId: string;
}): ClassicAutoRanking {
    const enabled = typeof seconds === 'number' && seconds > 0;
    const [phase, setPhase] = useState<Phase>('idle');
    const [left, setLeft] = useState(0);
    const sawRunning = useRef(false);

    // Each question starts over.
    useEffect(() => {
        sawRunning.current = false;
        setPhase('idle');
    }, [slideId]);

    useEffect(() => {
        if (!enabled) return;
        if (!timeUp) {
            // Running (or started again): wait for its time's up.
            sawRunning.current = true;
            setPhase('idle');
            return;
        }
        if (sawRunning.current) setPhase((p) => (p === 'idle' ? 'counting' : p));
    }, [enabled, timeUp]);

    useEffect(() => {
        if (phase !== 'counting' || !enabled) return undefined;
        const end = Date.now() + (seconds as number) * 1000;
        setLeft(seconds as number);
        const id = window.setInterval(() => {
            const ms = end - Date.now();
            if (ms <= 0) {
                window.clearInterval(id);
                setPhase('open');
            } else {
                setLeft(Math.ceil(ms / 1000));
            }
        }, 250);
        return () => window.clearInterval(id);
    }, [phase, enabled, seconds]);

    const show = useCallback(() => setPhase('open'), []);
    const hold = useCallback(() => setPhase('held'), []);
    const close = useCallback(() => setPhase('closed'), []);

    return {
        countdown: phase === 'counting' ? left : null,
        open: enabled && phase === 'open',
        available: enabled && timeUp,
        show,
        hold,
        close,
    };
}

// ------------------------------------------------------------------- controls ---

/** For the host's response bar: "Stay" + "Ranking in 5" while counting, else Ranking / Hide ranking. */
export function ClassicRankingControls({
    ranking,
    size = 'medium',
    onDark,
}: {
    ranking: ClassicAutoRanking;
    /** large = classroom panel (48 px+ touch targets). */
    size?: 'medium' | 'large';
    /** On a dark bar: the (transparent) secondary buttons get a card background to stay readable. */
    onDark?: boolean;
}) {
    if (!ranking.available) return null;
    const large = size === 'large';
    const buttonClass = large ? 'h-16 px-5 sm:min-w-0' : undefined;
    const secondaryClass = cn(buttonClass, onDark && 'bg-card');
    const trophy = <Trophy size={large ? 28 : 16} aria-hidden />;

    if (ranking.countdown != null) {
        return (
            <div className="flex items-center space-x-2">
                <MyButton buttonType="secondary" scale={size} className={secondaryClass} onClick={ranking.hold}>
                    Stay
                </MyButton>
                <MyButton buttonType="primary" scale={size} className={buttonClass} onClick={ranking.show}>
                    <span className="flex items-center space-x-2">
                        {trophy}
                        <span className="tabular-nums">{`Ranking in ${ranking.countdown}`}</span>
                    </span>
                </MyButton>
            </div>
        );
    }
    return (
        <MyButton
            buttonType={ranking.open ? 'secondary' : 'primary'}
            scale={size}
            className={ranking.open ? secondaryClass : buttonClass}
            onClick={ranking.open ? ranking.close : ranking.show}
        >
            <span className="flex items-center space-x-2">
                {trophy}
                <span>{ranking.open ? 'Hide ranking' : 'Ranking'}</span>
            </span>
        </MyButton>
    );
}

// ---------------------------------------------------------------------- board ---

interface RankingRow {
    rank: number;
    name: string;
    score: number;
    correct: number | null;
    /** Places gained since the last ranking (negative = dropped); null = no earlier ranking. */
    move: number | null;
    /** Points gained since the last ranking; null = no earlier ranking. */
    gained: number | null;
}

type Snapshot = Map<string, { rank: number; score: number }>;

/** Last ranking shown per session (in memory): `before` stays the baseline when one question's ranking is reopened. */
const lastRankings = new Map<string, { slideId: string; before: Snapshot | null; after: Snapshot }>();
const MAX_SESSIONS = 20;

const round2 = (n: unknown) => {
    const v = Number(n);
    return Number.isFinite(v) ? Math.round(v * 100) / 100 : 0;
};

/** The big screen is seen by the whole class: an email shows as its local part only. */
const displayName = (username: string) => {
    const at = username.indexOf('@');
    return at > 0 ? username.slice(0, at) : username;
};

function rankingRows(sessionId: string, slideId: string, entries: ClassicRankingEntry[]): RankingRow[] {
    const stored = lastRankings.get(sessionId);
    const before = stored ? (stored.slideId === slideId ? stored.before : stored.after) : null;
    const after: Snapshot = new Map(entries.map((e) => [e.username, { rank: e.rank, score: round2(e.total_score) }]));
    lastRankings.delete(sessionId);
    lastRankings.set(sessionId, { slideId, before, after });
    if (lastRankings.size > MAX_SESSIONS) {
        const oldest = lastRankings.keys().next().value;
        if (oldest !== undefined) lastRankings.delete(oldest);
    }
    return [...entries]
        .sort((a, b) => a.rank - b.rank)
        .slice(0, TOP)
        .map((e) => {
            const prev = before?.get(e.username);
            const score = round2(e.total_score);
            return {
                rank: e.rank,
                name: displayName(e.username),
                score,
                correct: typeof e.correct_count === 'number' ? e.correct_count : null,
                move: prev ? prev.rank - e.rank : null,
                gained: before ? round2(score - (prev?.score ?? 0)) : null,
            };
        });
}

function RankBadge({ rank }: { rank: number }) {
    if (rank === 1) return <Crown size={32} weight="fill" className="text-warning-500" aria-label="1st" />;
    if (rank === 2) return <Medal size={32} weight="fill" className="text-neutral-400" aria-label="2nd" />;
    if (rank === 3) return <Medal size={32} weight="fill" className="text-primary-600" aria-label="3rd" />;
    return <span className="text-body font-semibold tabular-nums text-neutral-500">{`#${rank}`}</span>;
}

function MoveBadge({ move }: { move: number | null }) {
    if (move == null || move === 0) return null;
    const up = move > 0;
    return (
        <span
            className={cn(
                'flex items-center space-x-1 text-body font-semibold tabular-nums',
                up ? 'text-success-600' : 'text-danger-600'
            )}
            aria-label={up ? `Up ${move}` : `Down ${-move}`}
        >
            {up ? <ArrowUp size={16} weight="bold" aria-hidden /> : <ArrowDown size={16} weight="bold" aria-hidden />}
            <span>{Math.abs(move)}</span>
        </span>
    );
}

type BoardState = { status: 'loading' } | { status: 'error' } | { status: 'ready'; rows: RankingRow[] };

export function ClassicRankingBoard({
    open,
    sessionId,
    slideId,
    fetchRanking,
    onClose,
    className,
}: {
    open: boolean;
    sessionId: string;
    slideId: string;
    /** Must keep its identity (useCallback): a new function loads again. */
    fetchRanking: () => Promise<ClassicRankingEntry[]>;
    onClose: () => void;
    /** Room for the host's bars (e.g. top / bottom padding). */
    className?: string;
}) {
    const [state, setState] = useState<BoardState>({ status: 'loading' });
    const [attempt, setAttempt] = useState(0);

    useEffect(() => {
        if (!open) return undefined;
        let cancelled = false;
        setState({ status: 'loading' });
        fetchRanking()
            .then((entries) => {
                if (cancelled) return;
                const list = Array.isArray(entries) ? entries : [];
                setState({ status: 'ready', rows: rankingRows(sessionId, slideId, list) });
            })
            .catch(() => {
                if (!cancelled) setState({ status: 'error' });
            });
        return () => {
            cancelled = true;
        };
    }, [open, sessionId, slideId, fetchRanking, attempt]);

    // Esc hides it, as on a dialog.
    useEffect(() => {
        if (!open) return undefined;
        const onKey = (event: KeyboardEvent) => {
            if (event.key === 'Escape') onClose();
        };
        window.addEventListener('keydown', onKey);
        return () => window.removeEventListener('keydown', onKey);
    }, [open, onClose]);

    if (!open) return null;

    return (
        <div
            className={cn(
                'pointer-events-auto absolute inset-0 flex items-start justify-center overflow-y-auto bg-neutral-900/70 p-6',
                className
            )}
        >
            <section
                className="w-full max-w-3xl rounded-lg bg-card p-6 shadow-lg"
                aria-label="Leaderboard"
                aria-live="polite"
            >
                <header className="mb-4 flex items-start justify-between space-x-4">
                    <div className="flex items-center space-x-3">
                        <Trophy size={40} weight="fill" className="text-warning-500" aria-hidden />
                        <div>
                            <h2 className="text-h2 font-semibold text-neutral-800">Leaderboard</h2>
                            <p className="text-body text-neutral-500">Overall ranking so far</p>
                        </div>
                    </div>
                    <MyButton
                        buttonType="secondary"
                        layoutVariant="icon"
                        scale="large"
                        aria-label="Hide ranking"
                        title="Hide ranking"
                        onClick={onClose}
                    >
                        <X aria-hidden />
                    </MyButton>
                </header>

                {state.status === 'loading' ? (
                    <p className="py-10 text-center text-title text-neutral-500">Loading the ranking…</p>
                ) : state.status === 'error' ? (
                    <div className="flex flex-col items-center space-y-3 py-10 text-center">
                        <p className="text-title text-danger-600">Could not load the ranking.</p>
                        <MyButton buttonType="secondary" scale="medium" onClick={() => setAttempt((n) => n + 1)}>
                            Try again
                        </MyButton>
                    </div>
                ) : state.rows.length === 0 ? (
                    <p className="py-10 text-center text-title text-neutral-500">No scores yet.</p>
                ) : (
                    <ol className="space-y-1">
                        {state.rows.map((row) => (
                            // Top 3 big; the rest compact, so ten rows fit above the host's bar.
                            <li
                                key={`${row.rank}-${row.name}`}
                                className={cn(
                                    'flex items-center space-x-4 rounded-md border px-4',
                                    row.rank <= 3 ? 'border-primary-200 bg-primary-50 py-3' : 'border-border bg-card py-1'
                                )}
                            >
                                <span className="flex w-10 shrink-0 justify-center">
                                    <RankBadge rank={row.rank} />
                                </span>
                                <span
                                    className={cn(
                                        'min-w-0 flex-1 truncate font-semibold text-neutral-800',
                                        row.rank <= 3 ? 'text-h3' : 'text-title'
                                    )}
                                >
                                    {row.name}
                                </span>
                                <MoveBadge move={row.move} />
                                {row.correct != null ? (
                                    <span className="hidden shrink-0 text-body text-neutral-500 sm:inline">
                                        {`${row.correct} correct`}
                                    </span>
                                ) : null}
                                {row.gained != null && row.gained !== 0 ? (
                                    <span
                                        className={cn(
                                            'shrink-0 text-body font-semibold tabular-nums',
                                            row.gained > 0 ? 'text-success-600' : 'text-danger-600'
                                        )}
                                    >
                                        {row.gained > 0 ? `+${row.gained}` : `${row.gained}`}
                                    </span>
                                ) : null}
                                <span
                                    className={cn(
                                        'w-20 shrink-0 text-right font-semibold tabular-nums text-neutral-800',
                                        row.rank <= 3 ? 'text-h3' : 'text-title'
                                    )}
                                >
                                    {row.score}
                                </span>
                            </li>
                        ))}
                    </ol>
                )}
            </section>
        </div>
    );
}

// src/components/game/GameFinal.tsx
// Final card (GAME_FINAL): medal for the top 3, "You finished 7th of 32", score, accuracy, best
// streak. Stays after the session ends; without a GAME_FINAL the learner leaderboard fills it in.
import React, { useEffect, useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { GameAvatarView, haptic } from '@/game-theme';
import type { GameFinalEvent, GameMedal, LearnerLeaderboardEntry } from '@/types';
import { claimCelebration, displayName, formatPoints, ordinal } from '@/lib/gameShow';
import { fetchLearnerLeaderboard } from '@/services/gameShowApi';
import { useGameShow } from './GameShowContext';

type FinalStats = Omit<GameFinalEvent, 'type'>;

const MEDAL: Record<GameMedal, { emoji: string; word: string; moment: 'podium_hit_1' | 'podium_hit_2' | 'podium_hit_3' }> = {
    GOLD: { emoji: '🥇', word: 'Gold', moment: 'podium_hit_1' },
    SILVER: { emoji: '🥈', word: 'Silver', moment: 'podium_hit_2' },
    BRONZE: { emoji: '🥉', word: 'Bronze', moment: 'podium_hit_3' },
};

interface GameFinalCardProps {
    stats: FinalStats;
    celebrationKey: string;
    ended: boolean;
}

export const GameFinalCard: React.FC<GameFinalCardProps> = ({ stats, celebrationKey, ended }) => {
    const { theme, play, celebrate, announce } = useGameShow();
    const navigate = useNavigate();
    const medal = stats.medal && MEDAL[stats.medal] ? MEDAL[stats.medal] : null;

    useEffect(() => {
        announce(
            stats.rank != null && stats.total_players != null
                ? `You finished ${ordinal(stats.rank)} of ${stats.total_players} with ${stats.score} points${medal ? `. ${medal.word} medal` : ''}.`
                : `All done. You scored ${stats.score} points.`
        );
        if (!claimCelebration(`final:${celebrationKey}`)) return;
        if (medal) {
            play(medal.moment);
            haptic('correct');
            celebrate();
        } else {
            play('scoreboard');
        }
        // once per final card
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [celebrationKey]);

    return (
        <div className="gt-surface gs-card gs-stack gt-animate-rise">
            {medal ? (
                <span className="gs-medal-emoji" role="img" aria-label={`${medal.word} medal`}>
                    {medal.emoji}
                </span>
            ) : stats.rank != null ? (
                <span className="gt-medal gs-final-medal" aria-hidden="true">
                    {stats.rank}
                </span>
            ) : null}
            <h2 className="gt-heading gs-title">{medal ? theme.copy.podiumTitle : 'Final results'}</h2>
            {stats.rank != null && stats.total_players != null ? (
                <p className="gs-subtitle">
                    You finished <strong>{ordinal(stats.rank)}</strong> of {stats.total_players}
                </p>
            ) : (
                <p className="gs-subtitle">Thanks for taking part!</p>
            )}
            <p className="gs-points">{formatPoints(stats.score)}</p>
            <p className="gs-small gt-muted">points</p>
            <div className="gs-stats">
                <div className="gs-stat">
                    <span className="gs-stat-value">{Math.round(stats.accuracy)}%</span>
                    <span className="gs-stat-label">Accuracy</span>
                </div>
                <div className="gs-stat">
                    <span className="gs-stat-value">{stats.best_streak}</span>
                    <span className="gs-stat-label">Best streak</span>
                </div>
                <div className="gs-stat">
                    <span className="gs-stat-value">
                        {stats.correct_count}/{stats.scored_questions}
                    </span>
                    <span className="gs-stat-label">Correct</span>
                </div>
            </div>
            <p className="gs-small gt-muted">{ended ? 'Thanks for taking part!' : 'Waiting for the host…'}</p>
            {ended ? (
                <button type="button" className="gt-btn" onClick={() => navigate('/')}>
                    Back to join page
                </button>
            ) : null}
        </div>
    );
};

const isMe = (username: string) => {
    const names = new Set([username.trim().toLowerCase(), displayName(username).toLowerCase()]);
    return (entryName: string | null | undefined) => names.has((entryName || '').trim().toLowerCase());
};

const statsFromEntry = (entry: LearnerLeaderboardEntry, players: number): FinalStats => {
    const scored = entry.scored_questions ?? entry.total_mcq_questions ?? 0;
    const score = Math.round(entry.total_score ?? 0);
    const medal: GameMedal | null = score > 0 ? (entry.rank === 1 ? 'GOLD' : entry.rank === 2 ? 'SILVER' : entry.rank === 3 ? 'BRONZE' : null) : null;
    return {
        rank: entry.rank,
        total_players: players,
        score,
        correct_count: entry.correct_count ?? 0,
        scored_questions: scored,
        accuracy: scored > 0 ? Math.round(((entry.correct_count ?? 0) * 100) / scored) : 0,
        best_streak: entry.best_streak ?? 0,
        medal,
    };
};

interface GameEndScreenProps {
    sessionId: string;
    username: string;
    final: FinalStats | null;
    resultsShared: boolean;
    imageUrl: (avatarId: string) => string;
}

type BoardState = { status: 'loading' } | { status: 'ok'; entries: LearnerLeaderboardEntry[] } | { status: 'none' };

/** After the session ends: the final card (event, saved, or from the leaderboard) + top of the board. */
export const GameEndScreen: React.FC<GameEndScreenProps> = ({ sessionId, username, final, resultsShared, imageUrl }) => {
    const navigate = useNavigate();
    const [board, setBoard] = useState<BoardState>(resultsShared ? { status: 'loading' } : { status: 'none' });

    useEffect(() => {
        if (!resultsShared) return;
        const controller = new AbortController();
        fetchLearnerLeaderboard(sessionId, controller.signal).then((res) => {
            if (controller.signal.aborted) return;
            setBoard(res.ok && res.entries.length > 0 ? { status: 'ok', entries: res.entries } : { status: 'none' });
        });
        return () => controller.abort();
    }, [sessionId, resultsShared]);

    const matchMe = useMemo(() => isMe(username), [username]);
    const entries = board.status === 'ok' ? board.entries : [];
    const myEntry = entries.find((e) => matchMe(e.username));
    const stats = final ?? (myEntry ? statsFromEntry(myEntry, entries.length) : null);
    const top = entries.slice(0, 10);
    const showMe = myEntry && !top.includes(myEntry);

    if (!stats && board.status === 'loading') {
        return (
            <div className="gs-screen is-center">
                <p className="gs-text gt-muted" role="status">
                    Loading your results…
                </p>
            </div>
        );
    }

    return (
        <div className="gs-screen is-center">
            {stats ? (
                <GameFinalCard stats={stats} celebrationKey={sessionId} ended />
            ) : (
                <div className="gt-surface gs-card gs-stack gt-animate-rise">
                    <span className="gs-badge is-accent" aria-hidden="true">
                        ★
                    </span>
                    <h2 className="gt-heading gs-title">That's a wrap!</h2>
                    <p className="gs-text">Thanks for taking part. You can close this window now.</p>
                    <button type="button" className="gt-btn" onClick={() => navigate('/')}>
                        Back to join page
                    </button>
                </div>
            )}
            {top.length > 0 ? (
                <section className="gs-board" aria-label="Leaderboard">
                    {top.map((e) => (
                        <BoardRow key={`${e.rank}-${e.username}`} entry={e} me={matchMe(e.username)} imageUrl={imageUrl} />
                    ))}
                    {showMe && myEntry ? <BoardRow entry={myEntry} me imageUrl={imageUrl} /> : null}
                </section>
            ) : null}
        </div>
    );
};

const BoardRow: React.FC<{ entry: LearnerLeaderboardEntry; me: boolean; imageUrl: (id: string) => string }> = ({ entry, me, imageUrl }) => (
    <div className={`gt-row${me ? ' is-me' : ''}`} data-rank={entry.rank}>
        <span className="gt-row-rank">{entry.rank}</span>
        <GameAvatarView avatar={entry.avatar ?? null} size="sm" imageUrl={imageUrl} />
        <span className="gt-row-name">
            {entry.username}
            {me ? <span className="sr-only"> (you)</span> : null}
        </span>
        {me ? <span className="gt-row-meta">You</span> : null}
        <span className="gt-row-score">{formatPoints(entry.total_score)}</span>
    </div>
);

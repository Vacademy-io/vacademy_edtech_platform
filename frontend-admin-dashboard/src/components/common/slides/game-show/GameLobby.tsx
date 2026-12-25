/**
 * Game Show lobby (big screen): themed stage, join URL + big code + QR, players popping in
 * with their avatars ('join' sound), player count, click a player → Reset avatar
 * (moderation), live theme switcher, sound controls, Start (unlocks audio inside the click).
 *
 * Props-driven: the surface owns the presenter stream (players) and the network calls.
 */
import { AnimatePresence, motion } from 'framer-motion';
import { useEffect, useMemo, useRef, useState } from 'react';
import QRCode from 'react-qr-code';
import { GameAvatarView, resolveGameTheme } from '../game-theme';
import type { GameThemeId } from '../game-theme';
import { playerDisplayName } from './gameShowModel';
import { playGameMoment, setStageMusic, unlockStageSound } from './gameSound';
import { GameStageFrame } from './GameStageFrame';
import { GameThemeSwitcher } from './GameThemeSwitcher';
import type { GamePlayer } from './types';

export interface GameLobbyProps {
    themeId?: string | null;
    /** Deck / session title. */
    title?: string;
    joinCode: string;
    /** Full join URL (QR + text). */
    joinUrl: string;
    /** Shown instead of the full URL, e.g. "engage.vacademy.io/ABC123". */
    joinUrlLabel?: string;
    /** Show the QR (default true). */
    showQr?: boolean;
    /** Participants from the presenter stream (INACTIVE ones are hidden). */
    players: GamePlayer[];
    /** Presenter stream state; Start waits for 'connected' like the classic waiting room. */
    connection?: 'connecting' | 'connected' | 'reconnecting' | 'closed';
    onStart: () => void;
    isStarting?: boolean;
    onCancel?: () => void;
    cancelLabel?: string;
    /** POST /game/theme; resolve when done (the caller updates themeId). */
    onThemeChange?: (themeId: GameThemeId) => Promise<void> | void;
    /** POST /avatar-reset for one player. */
    onResetAvatar?: (username: string) => Promise<void> | void;
    /** img_… avatar → URL (learner avatar-image GET). */
    avatarImageUrl?: (avatarId: string) => string;
}

const ACTIVE = (p: GamePlayer) => (p.status || '').toUpperCase() !== 'INACTIVE';

export function GameLobby({
    themeId,
    title,
    joinCode,
    joinUrl,
    joinUrlLabel,
    showQr = true,
    players,
    connection = 'connected',
    onStart,
    isStarting,
    onCancel,
    cancelLabel = 'Back to editor',
    onThemeChange,
    onResetAvatar,
    avatarImageUrl,
}: GameLobbyProps) {
    const theme = resolveGameTheme(themeId);
    const active = useMemo(() => players.filter(ACTIVE), [players]);
    const [selected, setSelected] = useState<string | null>(null);
    const [resetting, setResetting] = useState(false);
    const seen = useRef<Set<string> | null>(null);
    const lastJoinSound = useRef(0);

    // Lobby music while the lobby is up (heard once audio is unlocked).
    useEffect(() => {
        setStageMusic('lobby');
        return () => setStageMusic(null);
    }, []);

    // 'join' sound for players who appear after the first list (throttled).
    useEffect(() => {
        const names = new Set(active.map((p) => p.username));
        if (seen.current) {
            let fresh = false;
            names.forEach((n) => {
                if (!seen.current?.has(n)) fresh = true;
            });
            const now = Date.now();
            if (fresh && now - lastJoinSound.current > 250) {
                lastJoinSound.current = now;
                playGameMoment('join');
            }
        }
        seen.current = names;
    }, [active]);

    useEffect(() => {
        if (selected && !active.some((p) => p.username === selected)) setSelected(null);
    }, [active, selected]);

    const selectedPlayer = selected ? active.find((p) => p.username === selected) : undefined;
    const startDisabled = !!isStarting || connection === 'connecting';

    const handleStart = () => {
        unlockStageSound(theme.id);
        onStart();
    };

    const handleReset = async () => {
        if (!selectedPlayer || !onResetAvatar) return;
        setResetting(true);
        try {
            await onResetAvatar(selectedPlayer.username);
            setSelected(null);
        } finally {
            setResetting(false);
        }
    };

    const handleTheme = async (id: GameThemeId) => {
        if (!onThemeChange) return;
        unlockStageSound();
        await onThemeChange(id);
        playGameMoment('theme_switch');
    };

    return (
        <GameStageFrame
            themeId={theme.id}
            cornerTools={onThemeChange ? <GameThemeSwitcher value={theme.id} onChange={handleTheme} /> : null}
        >
            <header className="gs-header">
                <div className="flex min-w-0 flex-col gap-1">
                    <p className="gt-heading gt-accent gs-title">{theme.copy.lobbyTitle}</p>
                    <p className="gt-muted gs-subtitle gs-clamp-2">{title ? `${title} · ${theme.copy.lobbySubtitle}` : theme.copy.lobbySubtitle}</p>
                </div>
            </header>

            <div className="gs-lobby">
                <section className="gt-surface gs-join" aria-label="How to join">
                    <p className="gt-muted gs-label">Join at</p>
                    <p className="gs-join-url gt-num">{joinUrlLabel || joinUrl}</p>
                    <p className="gt-muted gs-label">Join code</p>
                    <p className="gt-heading gt-num gt-accent gs-join-code" aria-label={`Join code ${joinCode.split('').join(' ')}`}>
                        {joinCode}
                    </p>
                    {showQr && joinUrl ? (
                        <div className="gs-qr" role="img" aria-label={`QR code to join: ${joinUrl}`}>
                            <QRCode value={joinUrl} size={256} level="M" />
                        </div>
                    ) : null}
                </section>

                <section className="gs-players-panel" aria-label="Participants">
                    <div className="flex items-baseline gap-4">
                        <span className="gt-heading gt-num gs-big-number" aria-live="polite">
                            {active.length}
                        </span>
                        <span className="gt-heading gs-subtitle">{active.length === 1 ? 'participant' : 'participants'}</span>
                        {connection !== 'connected' ? (
                            <span className="gt-chip">{connection === 'connecting' ? 'Connecting…' : 'Reconnecting…'}</span>
                        ) : null}
                    </div>

                    {active.length === 0 ? (
                        <div className="gt-surface flex flex-1 flex-col items-center justify-center gap-2 p-6 text-center">
                            <p className="gt-heading gs-subtitle">Waiting for people to join…</p>
                            <p className="gt-muted gs-label">Scan the QR or type the code on your phone.</p>
                        </div>
                    ) : (
                        <div className="gs-players" role="list">
                            <AnimatePresence initial={false}>
                                {active.map((p) => {
                                    const name = playerDisplayName(p);
                                    return (
                                        <motion.div
                                            key={p.username}
                                            role="listitem"
                                            layout
                                            initial={{ opacity: 0, scale: 0.4 }}
                                            animate={{ opacity: 1, scale: 1 }}
                                            exit={{ opacity: 0, scale: 0.6 }}
                                            transition={{ type: 'spring', stiffness: 420, damping: 22 }}
                                        >
                                            <button
                                                type="button"
                                                className={`gs-player${selected === p.username ? ' is-selected' : ''}`}
                                                aria-pressed={selected === p.username}
                                                disabled={!onResetAvatar}
                                                onClick={() => setSelected((s) => (s === p.username ? null : p.username))}
                                            >
                                                <GameAvatarView avatar={p.avatar} size="md" imageUrl={avatarImageUrl} />
                                                <span className="gs-player-name">{name}</span>
                                            </button>
                                        </motion.div>
                                    );
                                })}
                            </AnimatePresence>
                        </div>
                    )}

                    {selectedPlayer && onResetAvatar ? (
                        <div className="gt-surface gs-moderation" role="region" aria-label="Participant options">
                            <GameAvatarView avatar={selectedPlayer.avatar} size="md" imageUrl={avatarImageUrl} />
                            <span className="gt-heading">{playerDisplayName(selectedPlayer)}</span>
                            <button type="button" className="gt-btn" disabled={resetting} onClick={() => void handleReset()}>
                                {resetting ? 'Resetting…' : 'Reset avatar'}
                            </button>
                            <button type="button" className="gt-btn" onClick={() => setSelected(null)}>
                                Close
                            </button>
                            <span className="gt-muted gs-hint">Replaces their picture with a random animal.</span>
                        </div>
                    ) : null}
                </section>
            </div>

            <footer className="gs-controls">
                {onCancel ? (
                    <button type="button" className="gt-btn" onClick={onCancel} disabled={isStarting}>
                        {cancelLabel}
                    </button>
                ) : null}
                <button type="button" className="gt-btn-primary gs-btn-big" onClick={handleStart} disabled={startDisabled}>
                    {isStarting ? 'Starting…' : active.length === 0 ? 'Start anyway' : 'Start'}
                </button>
            </footer>
        </GameStageFrame>
    );
}

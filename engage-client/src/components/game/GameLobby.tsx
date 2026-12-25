// src/components/game/GameLobby.tsx
// Game Show lobby (session INIT): "You're in, {name}!", avatar + change, theme copy, sound toggle.
import React, { useEffect, useState } from 'react';
import { GameAvatarView } from '@/game-theme';
import { useGameShow } from './GameShowContext';

interface GameLobbyProps {
    name: string;
    avatar: string | null;
    sessionTitle?: string;
    onChangeAvatar: () => void;
}

const QUIP_ROTATE_MS = 6000;

export const GameLobby: React.FC<GameLobbyProps> = ({ name, avatar, sessionTitle, onChangeAvatar }) => {
    const { theme, phoneSounds, imageUrl } = useGameShow();
    const copy = theme.copy;
    const [quip, setQuip] = useState(0);

    useEffect(() => {
        if (copy.waiting.length < 2) return;
        const id = window.setInterval(() => setQuip((q) => q + 1), QUIP_ROTATE_MS);
        return () => window.clearInterval(id);
    }, [copy.waiting.length]);

    return (
        <div className="gs-screen is-center">
            <span className="gt-chip is-accent">{copy.lobbyTitle}</span>
            <GameAvatarView avatar={avatar} size="xl" imageUrl={imageUrl} className="gt-animate-pop-in" title="Your avatar" />
            <h1 className="gt-heading gs-title">You're in, {name}!</h1>
            <p className="gs-text gt-muted">Look for your name on the big screen.</p>
            <button type="button" className="gt-btn" onClick={onChangeAvatar}>
                Change avatar
            </button>

            <div className="gt-surface gs-card gs-stack">
                {sessionTitle ? <p className="gt-heading gs-subtitle">{sessionTitle}</p> : null}
                <p className="gs-text">{copy.lobbySubtitle}</p>
                {copy.waiting.length > 0 ? <p className="gs-small gt-muted">{copy.waiting[quip % copy.waiting.length]}</p> : null}
            </div>

            {phoneSounds ? (
                <p className="gs-small gt-muted">This session plays sounds on your phone. Use the sound button at the top to mute them.</p>
            ) : null}
        </div>
    );
};

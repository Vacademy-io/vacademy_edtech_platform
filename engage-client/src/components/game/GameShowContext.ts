// src/components/game/GameShowContext.ts
import { createContext, useContext } from 'react';
import type { GameMoment, GameTheme } from '@/game-theme';

export interface GameShowContextValue {
    theme: GameTheme;
    /** Teacher chose phones-play-sounds; play() is silent otherwise (haptics are always on). */
    phoneSounds: boolean;
    play: (moment: GameMoment, opts?: { intensity?: number }) => void;
    /** Fire a confetti burst (themes without particles / reduced motion ignore it). */
    celebrate: () => void;
    /** The question screen says the learner is answering (avatar changes are off meanwhile). */
    setAnswering: (answering: boolean) => void;
    imageUrl: (avatarId: string) => string;
    /** Polite screen-reader announcement (one persistent live region in the shell). */
    announce: (text: string) => void;
}

export const GameShowContext = createContext<GameShowContextValue | null>(null);

export const useGameShow = (): GameShowContextValue => {
    const ctx = useContext(GameShowContext);
    if (!ctx) throw new Error('useGameShow must be used inside GameShowController');
    return ctx;
};

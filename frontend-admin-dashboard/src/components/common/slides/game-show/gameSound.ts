/**
 * Stage sound helpers: the presenter is the 'stage' device (music + stingers), and every
 * stinger also posts an on-screen caption (shown by GameStageFrame on Clarity, or when asked).
 */
import { useSyncExternalStore } from 'react';
import { GAME_MOMENT_CAPTIONS, GameSoundEngine } from '../game-theme';
import type { GameMoment, GameMusic } from '../game-theme';

export interface GameCaption {
    moment: GameMoment;
    text: string;
    /** Increments on every caption, so the same moment twice still re-renders. */
    seq: number;
}

let caption: GameCaption | null = null;
let seq = 0;
let clearTimer: ReturnType<typeof setTimeout> | undefined;
const listeners = new Set<() => void>();

function emit(): void {
    listeners.forEach((l) => l());
}

function subscribe(listener: () => void): () => void {
    listeners.add(listener);
    return () => {
        listeners.delete(listener);
    };
}

function getCaption(): GameCaption | null {
    return caption;
}

/** The engine set up for the big screen. Safe to call often. */
export function stageSoundEngine(): GameSoundEngine {
    const engine = GameSoundEngine.get();
    if (engine.getConfig().device !== 'stage') engine.configure({ device: 'stage' });
    return engine;
}

/**
 * Call inside the Start Live / Start click (a user gesture): configures the stage device,
 * unlocks audio and applies the theme.
 */
export function unlockStageSound(themeId?: string | null): void {
    const engine = stageSoundEngine();
    if (themeId) engine.setTheme(themeId);
    void engine.unlock();
}

/** Plays a stinger and posts its caption. */
export function playGameMoment(moment: GameMoment, opts?: { intensity?: number }): void {
    stageSoundEngine().play(moment, opts);
    seq += 1;
    caption = { moment, text: GAME_MOMENT_CAPTIONS[moment], seq };
    emit();
    if (clearTimer) clearTimeout(clearTimer);
    clearTimer = setTimeout(() => {
        caption = null;
        emit();
    }, 2200);
}

export function setStageMusic(music: GameMusic): void {
    stageSoundEngine().setMusic(music);
}

export function setStageIntensity(value: number): void {
    stageSoundEngine().setIntensity(value);
}

/** The latest sound caption (null 2.2 s after it played). */
export function useGameCaption(): GameCaption | null {
    return useSyncExternalStore(subscribe, getCaption, getCaption);
}

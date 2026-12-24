/**
 * React binding for the sound engine (React 18 + 19: useSyncExternalStore).
 *
 * SYNCED FILE (see ../themes.ts header).
 */
import { useSyncExternalStore } from 'react';
import { GameSoundEngine } from './engine';
import type { GameSoundSnapshot } from './engine';
import type { GameSoundSettings } from './types';

export function useGameSoundSnapshot(): GameSoundSnapshot {
    const engine = GameSoundEngine.get();
    return useSyncExternalStore(engine.subscribe, engine.getSnapshot, engine.getSnapshot);
}

export function useGameSound(): {
    engine: GameSoundEngine;
    settings: GameSoundSettings;
    setSettings: (p: Partial<GameSoundSettings>) => void;
    unlocked: boolean;
} {
    const engine = GameSoundEngine.get();
    const snap = useSyncExternalStore(engine.subscribe, engine.getSnapshot, engine.getSnapshot);
    return {
        engine,
        settings: snap.settings,
        setSettings: setSettingsBound,
        unlocked: snap.unlocked,
    };
}

function setSettingsBound(p: Partial<GameSoundSettings>): void {
    GameSoundEngine.get().setSettings(p);
}

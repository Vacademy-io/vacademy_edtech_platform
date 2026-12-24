/**
 * Mute toggle + music / effects sliders. Themed through gt- variables when inside
 * GameThemeRoot; readable (currentColor) outside it too. The toggle doubles as the unlock
 * gesture: the first tap creates and resumes the AudioContext.
 *
 * For the quiet themes (monsoon_calm, clarity) with showMusic, a "Background sound" switch
 * opts this device in to their optional beds (persisted).
 *
 * SYNCED FILE (see ../themes.ts header).
 */
import { useId } from 'react';
import type { ChangeEvent, JSX } from 'react';
import { GameSoundEngine } from './engine';
import { SOUND_PACKS } from './packs';
import { useGameSoundSnapshot } from './useGameSound';

function SpeakerIcon(props: { muted: boolean }): JSX.Element {
    return (
        <svg viewBox="0 0 24 24" width="1em" height="1em" aria-hidden="true" focusable="false" fill="none" stroke="currentColor" strokeWidth={2} strokeLinecap="round" strokeLinejoin="round">
            <path d="M4 9.5h3.2L12 5.5v13l-4.8-4H4z" fill="currentColor" />
            {props.muted ? (
                <path d="M16 9.5l5 5M21 9.5l-5 5" />
            ) : (
                <>
                    <path d="M15.5 9a4.2 4.2 0 0 1 0 6" />
                    <path d="M18.2 6.4a8 8 0 0 1 0 11.2" />
                </>
            )}
        </svg>
    );
}

function isIOSWithoutAudioSession(): boolean {
    if (typeof navigator === 'undefined') return false;
    const ua = navigator.userAgent || '';
    const ios = /iPad|iPhone|iPod/.test(ua) || (/Macintosh/.test(ua) && (navigator.maxTouchPoints ?? 0) > 1);
    return ios && !('audioSession' in navigator);
}

export function GameSoundControls(props: { showMusic?: boolean; className?: string }): JSX.Element {
    const { showMusic = true, className } = props;
    const engine = GameSoundEngine.get();
    const snap = useGameSoundSnapshot();
    const { settings, unlocked, themeId, config } = snap;
    const id = useId();
    const quiet = SOUND_PACKS[themeId].quietMusic;
    const silent = settings.muted || !unlocked;

    const onToggle = () => {
        if (!unlocked) {
            void engine.unlock();
            if (settings.muted) engine.setSettings({ muted: false });
            return;
        }
        engine.setSettings({ muted: !settings.muted });
    };

    const onVolume = (key: 'musicVolume' | 'sfxVolume') => (e: ChangeEvent<HTMLInputElement>) => {
        engine.setSettings({ [key]: Number(e.target.value) / 100 });
    };

    const label = !unlocked ? 'Turn sound on' : settings.muted ? 'Sound off' : 'Sound on';
    const aria = !unlocked ? 'Turn game sound on' : settings.muted ? 'Unmute game sound' : 'Mute game sound';
    const cls = ['gt-sound-controls', silent ? 'is-disabled' : '', className ?? ''].filter(Boolean).join(' ');

    return (
        <div className={cls} role="group" aria-label="Game sound">
            <button
                type="button"
                className={`gt-sound-toggle${silent ? ' is-muted' : ''}`}
                aria-pressed={unlocked && !settings.muted}
                aria-label={aria}
                onClick={onToggle}
            >
                <SpeakerIcon muted={silent} />
                <span className="gt-sound-label">{label}</span>
            </button>
            {showMusic ? (
                <label className="gt-sound-slider" htmlFor={`${id}-music`}>
                    <span>Music</span>
                    <input
                        id={`${id}-music`}
                        type="range"
                        min={0}
                        max={100}
                        step={5}
                        value={Math.round(settings.musicVolume * 100)}
                        onChange={onVolume('musicVolume')}
                        aria-valuetext={`${Math.round(settings.musicVolume * 100)}%`}
                    />
                </label>
            ) : null}
            <label className="gt-sound-slider" htmlFor={`${id}-sfx`}>
                <span>Effects</span>
                <input
                    id={`${id}-sfx`}
                    type="range"
                    min={0}
                    max={100}
                    step={5}
                    value={Math.round(settings.sfxVolume * 100)}
                    onChange={onVolume('sfxVolume')}
                    aria-valuetext={`${Math.round(settings.sfxVolume * 100)}%`}
                />
            </label>
            {showMusic && quiet ? (
                <label className="gt-sound-check" htmlFor={`${id}-calm`}>
                    <input
                        id={`${id}-calm`}
                        type="checkbox"
                        checked={config.calmMusic}
                        onChange={(e) => engine.configure({ calmMusic: e.target.checked })}
                    />
                    <span>{themeId === 'monsoon_calm' ? 'Rain & kalimba' : 'Soft background'}</span>
                </label>
            ) : null}
            {unlocked && !settings.muted && isIOSWithoutAudioSession() ? (
                <span className="gt-sound-hint">No sound? Check the silent switch.</span>
            ) : null}
        </div>
    );
}

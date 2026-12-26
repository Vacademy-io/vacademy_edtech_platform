/**
 * GameSoundEngine — one AudioContext per device, created lazily on unlock().
 *
 *   players ─► duck ─► musicBus ─┐
 *   voices ─────────► sfxBus ────┼─► mix ─► compressor ─► master (mute fade) ─► speakers
 *   reverb send ─► Convolver ────┘          (no convolver on phones / ≤ 4 cores)
 *
 * - Ticks duck the music −9 dB; mute, music changes and stopAll fade (150–300 ms).
 * - Music loops run on a lookahead scheduler (25 ms timer, 100 ms ahead; 1.2 s while hidden).
 * - Polyphony cap: 6 voices on phones / low-power devices, 14 elsewhere (oldest is stolen).
 * - iOS: unlock() plays a silent looping <audio> (or sets navigator.audioSession to 'playback'
 *   on iOS 17+) so the hardware silent switch does not mute Web Audio, and resumes the context
 *   on visibilitychange and on the next tap.
 * - Music plays on 'stage' devices only, unless configure({ phoneMusic: true }).
 *   monsoon_calm and clarity are quiet themes: their beds play only after
 *   configure({ calmMusic: true }) (persisted) and while musicVolume > 0.
 *
 * SYNCED FILE (see ../themes.ts header).
 */
import { DEFAULT_GAME_THEME, resolveGameTheme } from '../themes';
import type { GameThemeId } from '../themes';
import { SOUND_PACKS } from './packs';
import type { MusicDef, MusicEnv, ThemePack } from './packs';
import { Synth, makeImpulse, makeNoiseBuffer, makePinkBuffer } from './synth';
import type { SynthResources } from './synth';
import type { GameMoment, GameMusic, GameSoundConfig, GameSoundSettings } from './types';

export const GAME_SOUND_STORAGE_KEY = 'vgame_sound_v1';

const DEFAULT_SETTINGS: GameSoundSettings = { muted: false, musicVolume: 0.6, sfxVolume: 0.85 };
const DEFAULT_CONFIG: GameSoundConfig = { device: 'auto', phoneMusic: false, calmMusic: false };

const DUCKING: ReadonlySet<GameMoment> = new Set<GameMoment>(['tick', 'last5_tick', 'countdown_tick']);
const DUCK_LEVEL = 0.355; // −9 dB
const MUTE_FADE = 0.25;
const MUSIC_FADE_MS = 300;
const SCHEDULE_AHEAD = 0.1;
const SCHEDULE_AHEAD_HIDDEN = 1.2;
const TIMER_MS = 25;

export interface GameSoundSnapshot {
    settings: GameSoundSettings;
    unlocked: boolean;
    themeId: GameThemeId;
    music: GameMusic;
    config: GameSoundConfig;
    device: 'stage' | 'phone';
}

interface Voice {
    group: GainNode;
    synth: Synth;
    end: number;
    moment: GameMoment;
}

type WebkitWindow = Window & { webkitAudioContext?: typeof AudioContext };
type SessionNavigator = Navigator & { audioSession?: { type: string } };

function clamp01(v: unknown, fallback: number): number {
    const n = typeof v === 'number' && Number.isFinite(v) ? v : fallback;
    return Math.min(1, Math.max(0, n));
}

function isBrowser(): boolean {
    return typeof window !== 'undefined' && typeof document !== 'undefined';
}

function isIOS(): boolean {
    if (typeof navigator === 'undefined') return false;
    const ua = navigator.userAgent || '';
    return /iPad|iPhone|iPod/.test(ua) || (/Macintosh/.test(ua) && (navigator.maxTouchPoints ?? 0) > 1);
}

function detectPhone(): boolean {
    if (!isBrowser()) return false;
    const coarse = typeof window.matchMedia === 'function' && window.matchMedia('(pointer: coarse)').matches;
    const w = window.screen?.width ?? 1280;
    const h = window.screen?.height ?? 800;
    return coarse && Math.min(w, h) < 820;
}

function lowPower(): boolean {
    if (typeof navigator === 'undefined') return false;
    const hc = navigator.hardwareConcurrency;
    return typeof hc === 'number' && hc > 0 && hc <= 4;
}

/** 0.05 s of 8-bit silence as a WAV data URL (built at runtime, no asset file). */
function silentWavUrl(): string {
    const rate = 8000;
    const n = 400;
    const bytes = new Uint8Array(44 + n);
    const view = new DataView(bytes.buffer);
    const put = (o: number, s: string) => {
        for (let i = 0; i < s.length; i++) bytes[o + i] = s.charCodeAt(i);
    };
    put(0, 'RIFF');
    view.setUint32(4, 36 + n, true);
    put(8, 'WAVE');
    put(12, 'fmt ');
    view.setUint32(16, 16, true);
    view.setUint16(20, 1, true);
    view.setUint16(22, 1, true);
    view.setUint32(24, rate, true);
    view.setUint32(28, rate, true);
    view.setUint16(32, 1, true);
    view.setUint16(34, 8, true);
    put(36, 'data');
    view.setUint32(40, n, true);
    bytes.fill(128, 44);
    let bin = '';
    for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i] ?? 128);
    return `data:audio/wav;base64,${btoa(bin)}`;
}

function rampTo(param: AudioParam, value: number, now: number, seconds: number): void {
    param.cancelScheduledValues(now);
    param.setValueAtTime(param.value, now);
    param.linearRampToValueAtTime(value, now + Math.max(0.005, seconds));
}

// ---- music player ----------------------------------------------------------------------------

class MusicPlayer {
    readonly key: string;
    private readonly res: SynthResources;
    private readonly def: MusicDef;
    private readonly out: GainNode;
    private readonly env: MusicEnv;
    private readonly isSilent: () => boolean;
    private timer: ReturnType<typeof setInterval> | null = null;
    private nextTime = 0;
    private index = 0;
    private intensity = 0;
    private stopLayers: (() => void) | null = null;
    private stopped = false;

    constructor(key: string, res: SynthResources, def: MusicDef, dest: AudioNode, isSilent: () => boolean, intensity: number) {
        this.key = key;
        this.res = res;
        this.def = def;
        this.isSilent = isSilent;
        this.intensity = intensity;
        this.out = res.ctx.createGain();
        this.out.gain.value = 0;
        this.out.connect(dest);
        this.env = { res, out: this.out, state: {} };
    }

    start(fadeMs: number): void {
        const ctx = this.res.ctx;
        const now = ctx.currentTime;
        this.out.gain.setValueAtTime(0, now);
        this.out.gain.linearRampToValueAtTime(this.def.gain ?? 1, now + fadeMs / 1000);
        this.nextTime = now + 0.06;
        try {
            this.stopLayers = this.def.start?.(this.env, now) ?? null;
        } catch {
            this.stopLayers = null;
        }
        this.timer = setInterval(() => this.tick(), TIMER_MS);
        this.tick();
    }

    private stepDuration(): number {
        const boost = this.def.tempoBoost && this.intensity >= 0.8 ? this.def.tempoBoost : 1;
        return 60 / (this.def.bpm * boost) / this.def.stepsPerBeat;
    }

    private tick(): void {
        if (this.stopped) return;
        const ctx = this.res.ctx;
        const hidden = typeof document !== 'undefined' && document.visibilityState === 'hidden';
        const horizon = ctx.currentTime + (hidden ? SCHEDULE_AHEAD_HIDDEN : SCHEDULE_AHEAD);
        const stepsPerBar = this.def.stepsPerBeat * this.def.beatsPerBar;
        let guard = 0;
        while (this.nextTime < horizon && guard++ < 64) {
            const stepDur = this.stepDuration();
            // Late steps (timer throttled) are skipped, never played in a burst.
            if (this.nextTime >= ctx.currentTime - 0.02 && !this.isSilent()) {
                const step = this.index % stepsPerBar;
                const bar = Math.floor(this.index / stepsPerBar) % this.def.bars;
                const swing = this.def.swing && step % 2 === 1 ? this.def.swing * stepDur : 0;
                const s = new Synth(this.res, this.out);
                try {
                    this.def.step(s, { t: this.nextTime + swing, step, bar, index: this.index, stepDur, intensity: this.intensity }, this.env);
                } catch {
                    /* never let one bad step stop the loop */
                }
            }
            this.nextTime += stepDur;
            this.index++;
        }
        if (this.nextTime < ctx.currentTime - 0.5) this.nextTime = ctx.currentTime + 0.05;
    }

    setIntensity(value: number): void {
        const prev = this.intensity;
        this.intensity = value;
        if (prev < 0.8 && value >= 0.8 && this.def.onRise && !this.isSilent()) {
            const s = new Synth(this.res, this.out);
            try {
                this.def.onRise(s, this.res.ctx.currentTime + 0.02, this.env);
            } catch {
                /* ignore */
            }
        }
    }

    moment(m: GameMoment): void {
        if (!this.def.onMoment) return;
        try {
            this.def.onMoment(m, this.res.ctx.currentTime + 0.01, this.env);
        } catch {
            /* ignore */
        }
    }

    stop(fadeMs: number): void {
        if (this.stopped) return;
        this.stopped = true;
        if (this.timer) clearInterval(this.timer);
        this.timer = null;
        const now = this.res.ctx.currentTime;
        rampTo(this.out.gain, 0, now, fadeMs / 1000);
        setTimeout(() => {
            try {
                this.stopLayers?.();
            } catch {
                /* ignore */
            }
            this.out.disconnect();
        }, fadeMs + 120);
    }
}

// ---- engine ---------------------------------------------------------------------------------

export class GameSoundEngine {
    private static instance: GameSoundEngine | null = null;

    /** Singleton. Safe to call during render / SSR (no AudioContext until unlock()). */
    static get(): GameSoundEngine {
        if (!GameSoundEngine.instance) GameSoundEngine.instance = new GameSoundEngine();
        return GameSoundEngine.instance;
    }

    private ctx: AudioContext | null = null;
    private res: SynthResources | null = null;
    private master: GainNode | null = null;
    private sfxBus: GainNode | null = null;
    private musicBus: GainNode | null = null;
    private duckNode: GainNode | null = null;
    private silentEl: HTMLAudioElement | null = null;
    private unlocked = false;
    private unlocking: Promise<void> | null = null;
    private listenersAttached = false;

    private settings: GameSoundSettings;
    private config: GameSoundConfig;
    private themeId: GameThemeId = DEFAULT_GAME_THEME;
    private desiredMusic: GameMusic = null;
    private player: MusicPlayer | null = null;
    private intensity = 0;
    private voices: Voice[] = [];
    private rollVoice: Voice | null = null;
    private countdownStep = 0;
    private lastCountdownAt = -10;

    private readonly listeners = new Set<() => void>();
    private snapshot: GameSoundSnapshot;

    private constructor() {
        const stored = this.load();
        this.settings = stored.settings;
        this.config = { ...DEFAULT_CONFIG, calmMusic: stored.calmMusic };
        this.snapshot = this.buildSnapshot();
    }

    // ---- persistence

    private load(): { settings: GameSoundSettings; calmMusic: boolean } {
        const fallback = { settings: { ...DEFAULT_SETTINGS }, calmMusic: false };
        if (!isBrowser()) return fallback;
        try {
            const raw = window.localStorage.getItem(GAME_SOUND_STORAGE_KEY);
            if (!raw) return fallback;
            const p = JSON.parse(raw) as Partial<GameSoundSettings> & { calmMusic?: unknown };
            return {
                settings: {
                    muted: typeof p.muted === 'boolean' ? p.muted : DEFAULT_SETTINGS.muted,
                    musicVolume: clamp01(p.musicVolume, DEFAULT_SETTINGS.musicVolume),
                    sfxVolume: clamp01(p.sfxVolume, DEFAULT_SETTINGS.sfxVolume),
                },
                calmMusic: p.calmMusic === true,
            };
        } catch {
            return fallback;
        }
    }

    private save(): void {
        if (!isBrowser()) return;
        try {
            window.localStorage.setItem(GAME_SOUND_STORAGE_KEY, JSON.stringify({ ...this.settings, calmMusic: this.config.calmMusic }));
        } catch {
            /* private mode / quota */
        }
    }

    // ---- subscription (useSyncExternalStore)

    readonly subscribe = (listener: () => void): (() => void) => {
        this.listeners.add(listener);
        return () => {
            this.listeners.delete(listener);
        };
    };

    /** Stable snapshot for useSyncExternalStore (internal; prefer useGameSound()). */
    readonly getSnapshot = (): GameSoundSnapshot => this.snapshot;

    private buildSnapshot(): GameSoundSnapshot {
        return {
            settings: { ...this.settings },
            unlocked: this.isUnlocked(),
            themeId: this.themeId,
            music: this.desiredMusic,
            config: { ...this.config },
            device: this.device(),
        };
    }

    private emit(): void {
        this.snapshot = this.buildSnapshot();
        for (const l of Array.from(this.listeners)) {
            try {
                l();
            } catch {
                /* listener errors never break audio */
            }
        }
    }

    // ---- device

    private device(): 'stage' | 'phone' {
        if (this.config.device === 'stage' || this.config.device === 'phone') return this.config.device;
        return detectPhone() ? 'phone' : 'stage';
    }

    private lite(): boolean {
        return this.device() === 'phone' || lowPower();
    }

    // ---- context + graph

    private ensureContext(): AudioContext | null {
        if (this.ctx) return this.ctx;
        if (!isBrowser()) return null;
        const Ctor = window.AudioContext ?? (window as WebkitWindow).webkitAudioContext;
        if (!Ctor) return null;
        let ctx: AudioContext;
        try {
            ctx = new Ctor({ latencyHint: 'interactive' });
        } catch {
            try {
                ctx = new Ctor();
            } catch {
                return null;
            }
        }
        const lite = this.lite();
        const master = ctx.createGain();
        master.gain.value = this.settings.muted ? 0 : 1;
        master.connect(ctx.destination);
        const comp = ctx.createDynamicsCompressor();
        comp.threshold.value = -18;
        comp.knee.value = 12;
        comp.ratio.value = 4;
        comp.attack.value = 0.005;
        comp.release.value = 0.2;
        comp.connect(master);
        const mix = ctx.createGain();
        mix.gain.value = 0.9;
        mix.connect(comp);
        const sfxBus = ctx.createGain();
        sfxBus.gain.value = this.sfxGain();
        sfxBus.connect(mix);
        const musicBus = ctx.createGain();
        musicBus.gain.value = this.musicGain();
        musicBus.connect(mix);
        const duck = ctx.createGain();
        duck.gain.value = 1;
        duck.connect(musicBus);

        let reverb: AudioNode | null = null;
        if (!lite) {
            try {
                const conv = ctx.createConvolver();
                conv.buffer = makeImpulse(ctx, 2.4, 3);
                const ret = ctx.createGain();
                ret.gain.value = 0.35;
                conv.connect(ret);
                ret.connect(mix);
                const send = ctx.createGain();
                send.connect(conv);
                reverb = send;
            } catch {
                reverb = null;
            }
        }

        this.res = {
            ctx,
            noise: makeNoiseBuffer(ctx, 2),
            pink: makePinkBuffer(ctx, 3),
            reverb,
            lite,
            pluckCache: new Map(),
        };
        this.ctx = ctx;
        this.master = master;
        this.sfxBus = sfxBus;
        this.musicBus = musicBus;
        this.duckNode = duck;
        ctx.onstatechange = () => this.emit();
        return ctx;
    }

    private sfxGain(): number {
        return this.settings.sfxVolume * this.settings.sfxVolume;
    }

    private musicGain(): number {
        return this.settings.musicVolume * this.settings.musicVolume;
    }

    private attachListeners(): void {
        if (this.listenersAttached || !isBrowser()) return;
        this.listenersAttached = true;
        document.addEventListener('visibilitychange', () => {
            const ctx = this.ctx;
            if (!ctx || !this.unlocked) return;
            if (document.visibilityState === 'visible') {
                ctx.resume().catch(() => {});
                this.silentEl?.play().catch(() => {});
            } else {
                this.silentEl?.pause();
                // Phones: save battery while hidden. The big screen keeps playing.
                if (this.res?.lite) ctx.suspend().catch(() => {});
            }
        });
        const resumeOnGesture = () => {
            const ctx = this.ctx;
            if (!ctx || !this.unlocked || document.visibilityState !== 'visible') return;
            if ((ctx.state as string) !== 'running') {
                ctx.resume().catch(() => {});
                this.silentEl?.play().catch(() => {});
            }
        };
        for (const type of ['touchend', 'click', 'keydown']) {
            document.addEventListener(type, resumeOnGesture, { capture: true, passive: true });
        }
    }

    private unlockIOS(): void {
        const nav = navigator as SessionNavigator;
        if (nav.audioSession && typeof nav.audioSession === 'object') {
            try {
                nav.audioSession.type = 'playback';
                return;
            } catch {
                /* fall back to the <audio> trick */
            }
        }
        if (!isIOS()) return;
        if (!this.silentEl) {
            const el = document.createElement('audio');
            el.setAttribute('x-webkit-airplay', 'deny');
            el.setAttribute('playsinline', '');
            el.preload = 'auto';
            el.loop = true;
            el.src = silentWavUrl();
            this.silentEl = el;
        }
        this.silentEl.play().catch(() => {});
    }

    // ---- public API

    /** Call inside a user gesture (Join tap / Start click). Safe to call many times. */
    unlock(): Promise<void> {
        if (!isBrowser()) return Promise.resolve();
        const ctx = this.ensureContext();
        if (!ctx) return Promise.resolve();
        // Everything up to resume() runs synchronously inside the gesture.
        this.unlockIOS();
        try {
            const src = ctx.createBufferSource();
            src.buffer = ctx.createBuffer(1, 1, ctx.sampleRate);
            src.connect(ctx.destination);
            src.start(0);
        } catch {
            /* ignore */
        }
        this.attachListeners();
        if (this.unlocking) return this.unlocking;
        const resumed = ctx.state === 'running' ? Promise.resolve() : ctx.resume();
        const run = resumed
            .catch(() => {})
            .then(() => {
                this.unlocked = (ctx.state as string) === 'running';
                this.unlocking = null;
                if (this.unlocked) this.applyMusic();
                this.emit();
            });
        this.unlocking = run;
        return run;
    }

    isUnlocked(): boolean {
        return this.unlocked && !!this.ctx && (this.ctx.state as string) === 'running';
    }

    setTheme(id?: string | null): void {
        const next = resolveGameTheme(id).id;
        if (next === this.themeId) return;
        this.themeId = next;
        this.applyMusic();
        this.emit();
    }

    getTheme(): GameThemeId {
        return this.themeId;
    }

    /**
     * Play a moment. No-op while locked, muted or sfxVolume = 0.
     * opts.intensity: streak count for 'streak'; 0..1 (3-2-1 position) for 'countdown_tick'.
     * opts.themeId: play another theme's sound without switching (picker previews).
     */
    play(moment: GameMoment, opts?: { intensity?: number; themeId?: string | null }): void {
        const ctx = this.ctx;
        const res = this.res;
        if (!ctx || !res || !this.sfxBus || !this.isUnlocked()) return;
        if (this.settings.muted || this.settings.sfxVolume <= 0) return;

        const now = ctx.currentTime;
        let step = 0;
        if (moment === 'countdown_tick') {
            if (opts?.intensity !== undefined && opts.intensity <= 1) {
                step = Math.round(clamp01(opts.intensity, 0) * 2);
            } else {
                step = now - this.lastCountdownAt < 1.6 ? this.countdownStep + 1 : 0;
            }
            this.countdownStep = step;
            this.lastCountdownAt = now;
        } else if (moment === 'go') {
            this.lastCountdownAt = -10;
        }

        if (DUCKING.has(moment)) this.duck(now);
        this.player?.moment(moment);

        const themeId = opts?.themeId ? resolveGameTheme(opts.themeId).id : this.themeId;
        const pack: ThemePack = SOUND_PACKS[themeId];
        const recipe = pack.moments[moment];
        if (!recipe) return;

        if (moment.startsWith('podium_hit') && this.rollVoice) {
            this.fadeVoice(this.rollVoice, 0.12);
            this.rollVoice = null;
        }

        this.pruneVoices(now);
        const cap = res.lite ? 6 : 14;
        while (this.voices.length >= cap) {
            const oldest = this.voices.shift();
            if (oldest) this.fadeVoice(oldest, 0.04);
        }

        const group = ctx.createGain();
        group.gain.value = 1;
        group.connect(this.sfxBus);
        const synth = new Synth(res, group);
        const t = now + 0.012;
        const intensity = moment === 'streak' ? Math.max(2, opts?.intensity ?? 2) : (opts?.intensity ?? this.intensity);
        try {
            recipe(synth, t, { intensity, step, lite: res.lite });
        } catch {
            group.disconnect();
            return;
        }
        const end = Math.max(synth.end, t + 0.05) + (synth.cleanups.length ? 1.5 : 0);
        const voice: Voice = { group, synth, end, moment };
        this.voices.push(voice);
        if (moment === 'podium_roll') this.rollVoice = voice;
        setTimeout(() => this.releaseVoice(voice), Math.max(50, (end - ctx.currentTime + 0.3) * 1000));
    }

    /** Short signature of a theme for picker cards (go + correct). Call inside a gesture. */
    previewTheme(id?: string | null): void {
        const themeId = resolveGameTheme(id).id;
        void this.unlock().then(() => {
            this.play('go', { themeId });
            setTimeout(() => this.play('correct', { themeId }), 650);
        });
    }

    setMusic(music: GameMusic): void {
        if (music === this.desiredMusic) return;
        this.desiredMusic = music;
        this.applyMusic();
        this.emit();
    }

    getMusic(): GameMusic {
        return this.desiredMusic;
    }

    setIntensity(value: number): void {
        this.intensity = clamp01(value, 0);
        this.player?.setIntensity(this.intensity);
    }

    stopAll(fadeMs = 250): void {
        this.desiredMusic = null;
        if (this.player) {
            this.player.stop(fadeMs);
            this.player = null;
        }
        for (const v of this.voices) this.fadeVoice(v, fadeMs / 1000);
        this.voices = [];
        this.rollVoice = null;
        this.emit();
    }

    getSettings(): GameSoundSettings {
        return { ...this.settings };
    }

    setSettings(p: Partial<GameSoundSettings>): void {
        const next: GameSoundSettings = {
            muted: typeof p.muted === 'boolean' ? p.muted : this.settings.muted,
            musicVolume: p.musicVolume === undefined ? this.settings.musicVolume : clamp01(p.musicVolume, this.settings.musicVolume),
            sfxVolume: p.sfxVolume === undefined ? this.settings.sfxVolume : clamp01(p.sfxVolume, this.settings.sfxVolume),
        };
        const mutedChanged = next.muted !== this.settings.muted;
        this.settings = next;
        this.save();
        const ctx = this.ctx;
        if (ctx && this.master && this.sfxBus && this.musicBus) {
            const now = ctx.currentTime;
            if (mutedChanged) rampTo(this.master.gain, next.muted ? 0 : 1, now, MUTE_FADE);
            rampTo(this.sfxBus.gain, this.sfxGain(), now, 0.15);
            rampTo(this.musicBus.gain, this.musicGain(), now, 0.15);
        }
        this.emit();
    }

    /** Device profile + music opt-ins (additive to the contract). */
    configure(p: Partial<GameSoundConfig>): void {
        const before = this.config.calmMusic;
        this.config = {
            device: p.device ?? this.config.device,
            phoneMusic: p.phoneMusic ?? this.config.phoneMusic,
            calmMusic: p.calmMusic ?? this.config.calmMusic,
        };
        if (before !== this.config.calmMusic) this.save();
        this.applyMusic();
        this.emit();
    }

    getConfig(): GameSoundConfig {
        return { ...this.config };
    }

    /** True when setMusic() would actually be heard for the current theme on this device. */
    musicAvailable(themeId?: string | null): boolean {
        const id = themeId ? resolveGameTheme(themeId).id : this.themeId;
        if (this.device() === 'phone' && !this.config.phoneMusic) return false;
        if (SOUND_PACKS[id].quietMusic && !this.config.calmMusic) return false;
        return true;
    }

    // ---- internals

    private applyMusic(): void {
        const ctx = this.ctx;
        const res = this.res;
        if (!ctx || !res || !this.duckNode || !this.isUnlocked()) return;
        const kind = this.desiredMusic;
        const def = kind && this.musicAvailable() ? SOUND_PACKS[this.themeId].music[kind] : undefined;
        const key = def && kind ? `${this.themeId}:${kind}` : null;
        if (key === (this.player?.key ?? null)) return;
        if (this.player) {
            this.player.stop(MUSIC_FADE_MS);
            this.player = null;
        }
        if (!def || !key) return;
        const player = new MusicPlayer(
            key,
            res,
            def,
            this.duckNode,
            () => this.settings.muted || this.settings.musicVolume <= 0,
            this.intensity
        );
        player.start(MUSIC_FADE_MS);
        this.player = player;
    }

    private duck(now: number): void {
        const g = this.duckNode?.gain;
        if (!g || !this.player) return;
        g.cancelScheduledValues(now);
        g.setValueAtTime(g.value, now);
        g.linearRampToValueAtTime(DUCK_LEVEL, now + 0.015);
        g.setValueAtTime(DUCK_LEVEL, now + 0.11);
        g.linearRampToValueAtTime(1, now + 0.32);
    }

    private pruneVoices(now: number): void {
        this.voices = this.voices.filter((v) => v.end > now);
    }

    private fadeVoice(v: Voice, seconds: number): void {
        const ctx = this.ctx;
        if (!ctx) return;
        const now = ctx.currentTime;
        try {
            rampTo(v.group.gain, 0, now, seconds);
        } catch {
            /* ignore */
        }
        for (const src of v.synth.sources) {
            try {
                src.stop(now + seconds + 0.02);
            } catch {
                /* already stopped */
            }
        }
        v.end = now + seconds + 0.05;
        setTimeout(() => this.releaseVoice(v), (seconds + 0.2) * 1000);
    }

    private releaseVoice(v: Voice): void {
        this.voices = this.voices.filter((x) => x !== v);
        if (this.rollVoice === v) this.rollVoice = null;
        for (const fn of v.synth.cleanups.splice(0)) {
            try {
                fn();
            } catch {
                /* ignore */
            }
        }
        try {
            v.group.disconnect();
        } catch {
            /* ignore */
        }
    }
}

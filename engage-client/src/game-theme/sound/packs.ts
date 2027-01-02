/**
 * Per-theme sound packs: a recipe per GameMoment plus music loops (lobby / question / podium).
 * Everything is synthesised (see synth.ts); every melody and rhythm here is an original motif.
 *
 * Moment options:
 *   countdown_tick: o.step 0,1,2 (3-2-1; the engine counts automatically)
 *   streak:         o.intensity = streak count (2, 3, 4…)
 *
 * SYNCED FILE (see ../themes.ts header).
 */
import type { GameThemeId } from '../themes';
import type { GameMoment } from './types';
import { hz, semis } from './synth';
import type { Synth, SynthResources } from './synth';

export interface MomentOpts {
    intensity: number;
    step: number;
    lite: boolean;
}

export type MomentRecipe = (s: Synth, t: number, o: MomentOpts) => void;

export interface MusicState {
    bed?: GainNode;
    bedLevel?: number;
    voice?: AudioNode;
}

export interface MusicEnv {
    res: SynthResources;
    out: AudioNode;
    state: MusicState;
}

export interface StepInfo {
    t: number;
    /** Step inside the bar. */
    step: number;
    /** Bar inside the loop. */
    bar: number;
    /** Global step counter since start. */
    index: number;
    stepDur: number;
    intensity: number;
}

export interface MusicDef {
    bpm: number;
    stepsPerBeat: number;
    beatsPerBar: number;
    bars: number;
    /** Delay applied to off-beat steps as a fraction of a step (swing). */
    swing?: number;
    /** Tempo multiplier once intensity ≥ 0.8 (last 5 s). */
    tempoBoost?: number;
    /** Player level (0..1). */
    gain?: number;
    /** Continuous layers (beds, drones). Returns a stop function. */
    start?: (env: MusicEnv, t: number) => (() => void) | void;
    step: (s: Synth, i: StepInfo, env: MusicEnv) => void;
    /** Called once when intensity crosses 0.8 upward (riser). */
    onRise?: (s: Synth, t: number, env: MusicEnv) => void;
    /** Called on every played moment while this loop runs (crowd swells…). */
    onMoment?: (moment: GameMoment, t: number, env: MusicEnv) => void;
}

export interface ThemePack {
    moments: Partial<Record<GameMoment, MomentRecipe>>;
    music: { lobby?: MusicDef; question?: MusicDef; podium?: MusicDef };
    /** Quiet theme: music plays only after the device opted in (config.calmMusic). */
    quietMusic: boolean;
}

// ---- helpers -------------------------------------------------------------------------------

const H = (names: string[]): number[] => names.map(hz);

function pickNote(names: string[]): number {
    return hz(names[Math.floor(Math.random() * names.length)] ?? 'C5');
}

function at<T>(list: readonly T[], i: number, fallback: T): T {
    return list[((i % list.length) + list.length) % list.length] ?? fallback;
}

/** Looping filtered noise bed with optional slow amplitude LFOs. */
function noiseBed(
    env: MusicEnv,
    t: number,
    o: { pink?: boolean; type: BiquadFilterType; freq: number; q?: number; gain: number; lfos?: [number, number][] }
): { gain: GainNode; stop: () => void } {
    const ctx = env.res.ctx;
    const src = ctx.createBufferSource();
    src.buffer = o.pink ? env.res.pink : env.res.noise;
    src.loop = true;
    const f = ctx.createBiquadFilter();
    f.type = o.type;
    f.frequency.value = o.freq;
    f.Q.value = o.q ?? 0.7;
    const g = ctx.createGain();
    g.gain.value = o.gain;
    src.connect(f);
    f.connect(g);
    g.connect(env.out);
    const stops: (() => void)[] = [() => src.stop()];
    for (const [rate, depth] of o.lfos ?? []) {
        const lfo = ctx.createOscillator();
        const lg = ctx.createGain();
        lfo.frequency.value = rate;
        lg.gain.value = depth;
        lfo.connect(lg);
        lg.connect(g.gain);
        lfo.start(t);
        stops.push(() => lfo.stop());
    }
    src.start(t, Math.random() * 1.5);
    return {
        gain: g,
        stop: () => {
            for (const fn of stops) {
                try {
                    fn();
                } catch {
                    /* already stopped */
                }
            }
            g.disconnect();
        },
    };
}

function swell(env: MusicEnv, t: number, factor: number, hold: number): void {
    const bed = env.state.bed;
    const base = env.state.bedLevel;
    if (!bed || base === undefined) return;
    const p = bed.gain;
    p.cancelScheduledValues(t);
    p.setValueAtTime(p.value, t);
    p.linearRampToValueAtTime(base * factor, t + 0.25);
    p.linearRampToValueAtTime(base, t + 0.25 + hold);
}

// =========================================================================== block_party

/** One mallet hit: sine body plus a quiet 4x partial that dies fast (marimba-like). */
function bpMallet(s: Synth, t: number, freq: number, dur = 0.22, gain = 0.07): void {
    s.tone({ t, freq, dur, gain, type: 'sine', attack: 0.002 });
    s.tone({ t, freq: freq * 4, dur: Math.min(0.06, dur), gain: gain * 0.25, type: 'sine', attack: 0.001 });
}

function bpRun(s: Synth, t: number, names: string[], gap: number, dur: number, gain: number): void {
    names.forEach((n, i) => bpMallet(s, t + i * gap, hz(n), dur, gain));
}

const BP_PENTA = ['G4', 'A4', 'B4', 'D5', 'E5'];
const BP_LOBBY_ROOTS = ['G1', 'E1', 'C2', 'D2'];
const BP_LOBBY_MELODY = [
    ['G5', 'D5', 'B4', 'D5', 'E5', 'D5', 'B4', 'A4'],
    ['E5', 'B4', 'G4', 'B4', 'D5', 'B4', 'G4', 'B4'],
    ['C5', 'E5', 'G5', 'E5', 'D5', 'C5', 'A4', 'C5'],
    ['D5', 'F#5', 'A5', 'F#5', 'E5', 'D5', 'A4', 'D5'],
];
const BP_PODIUM_ROOTS = ['C2', 'G1', 'A1', 'F1'];
const BP_PODIUM_MELODY = [
    ['C6', 'G5', 'E5', 'G5'],
    ['B5', 'G5', 'D5', 'G5'],
    ['A5', 'E5', 'C5', 'E5'],
    ['F5', 'A5', 'C6', 'A5'],
];

const blockParty: ThemePack = {
    quietMusic: false,
    moments: {
        join: (s, t) => {
            const f = pickNote(BP_PENTA);
            bpMallet(s, t, f, 0.14, 0.06);
            bpMallet(s, t + 0.07, f * 2, 0.18, 0.05);
        },
        countdown_tick: (s, t, o) => {
            const f = semis(hz('G4'), Math.min(2, o.step) * 4);
            bpMallet(s, t, f, 0.3, 0.09);
            s.snare({ t, gain: 0.08 });
            s.drum({ t, f0: 150, f1: 70, dur: 0.14, gain: 0.16, click: 0.05 });
        },
        go: (s, t) => {
            bpRun(s, t, ['G4', 'B4', 'D5', 'G5'], 0.05, 0.16, 0.07);
            bpMallet(s, t + 0.22, hz('G5'), 0.6, 0.08);
            s.drum({ t: t + 0.22, f0: 130, f1: 50, dur: 0.26, gain: 0.32 });
            s.cymbal({ t: t + 0.22, gain: 0.035, dur: 0.6 });
        },
        tick: (s, t) => bpMallet(s, t, 1568, 0.04, 0.035),
        last5_tick: (s, t) => {
            bpMallet(s, t, 1760, 0.06, 0.05);
            s.hat({ t, gain: 0.06, decay: 0.04 });
        },
        lock_in: (s, t) => {
            bpMallet(s, t, hz('D5'), 0.1, 0.06);
            bpMallet(s, t + 0.06, hz('A5'), 0.2, 0.06);
        },
        all_answered: (s, t) => {
            bpRun(s, t, ['D5', 'G5', 'B5', 'D6'], 0.055, 0.2, 0.06);
            s.snare({ t: t + 0.22, gain: 0.1 });
        },
        time_up: (s, t) => {
            s.tone({ t, freq: 880, glideTo: 220, glideTime: 0.45, dur: 0.5, gain: 0.07, type: 'triangle' });
            s.drum({ t, f0: 110, f1: 45, dur: 0.4, gain: 0.3 });
        },
        reveal: (s, t) => {
            s.roll({ t, dur: 0.6, rate0: 14, rate1: 28, gain: 0.14, hit: (at2, g) => s.snare({ t: at2, gain: g * 0.4 }) });
            bpMallet(s, t + 0.62, hz('E6'), 0.3, 0.06);
            s.cymbal({ t: t + 0.62, gain: 0.04, dur: 0.8 });
        },
        correct: (s, t) => {
            bpRun(s, t, ['G5', 'B5', 'D6'], 0.07, 0.18, 0.07);
            bpMallet(s, t + 0.21, hz('G6'), 0.5, 0.06);
            s.sparkle({ t: t + 0.3, gain: 0.035, count: 4 });
        },
        wrong: (s, t) => {
            s.tone({ t, freq: hz('D4'), dur: 0.18, gain: 0.08, type: 'triangle' });
            s.tone({ t: t + 0.2, freq: hz('C#4'), glideTo: hz('A3'), glideTime: 0.3, dur: 0.34, gain: 0.08, type: 'triangle' });
        },
        no_answer: (s, t) => {
            s.tone({ t, freq: hz('A4'), glideTo: hz('E4'), glideTime: 0.28, dur: 0.32, gain: 0.07, type: 'sine' });
        },
        streak: (s, t, o) => {
            const n = Math.min(6, Math.max(2, Math.round(o.intensity)));
            bpRun(s, t, ['G5', 'A5', 'B5', 'D6', 'E6', 'G6'].slice(0, n), 0.05, 0.14, 0.055);
            if (n >= 3) s.snare({ t: t + n * 0.05, gain: 0.08 });
        },
        rank_up: (s, t) => {
            s.tone({ t, freq: 600, glideTo: 1800, glideTime: 0.2, dur: 0.22, gain: 0.04, type: 'sine' });
            bpMallet(s, t + 0.22, hz('B5'), 0.24, 0.05);
        },
        scoreboard: (s, t) => {
            s.sweep({ t, dur: 0.35, from: 600, to: 2400, gain: 0.06, peakAt: 0.5 });
            [0.36, 0.46, 0.56].forEach((dt, i) => bpMallet(s, t + dt, hz(['D5', 'G5', 'B5'][i] ?? 'B5'), 0.16, 0.055));
        },
        podium_roll: (s, t) => {
            s.roll({ t, dur: 3, rate0: 8, rate1: 30, gain: 0.26, hit: (at2, g) => s.snare({ t: at2, gain: g * 0.35 }) });
        },
        podium_hit_3: (s, t) => {
            bpRun(s, t, ['E5', 'G5', 'B5'], 0.04, 0.4, 0.05);
            s.drum({ t, f0: 130, f1: 55, dur: 0.24, gain: 0.28 });
        },
        podium_hit_2: (s, t) => {
            bpRun(s, t, ['F#5', 'A5', 'D6'], 0.04, 0.3, 0.05);
            bpRun(s, t + 0.24, ['G5', 'B5', 'E6'], 0.04, 0.5, 0.055);
            s.drum({ t: t + 0.24, f0: 130, f1: 55, dur: 0.24, gain: 0.3 });
        },
        podium_hit_1: (s, t) => {
            bpRun(s, t, ['G4', 'B4', 'D5', 'G5', 'B5', 'D6'], 0.06, 0.2, 0.06);
            bpMallet(s, t + 0.4, hz('G6'), 1, 0.06);
            bpMallet(s, t + 0.4, hz('D6'), 1, 0.05);
            s.bass({ t: t + 0.4, freq: hz('G2'), dur: 0.9, gain: 0.26 });
            s.drum({ t: t + 0.4, f0: 130, f1: 50, dur: 0.3, gain: 0.34 });
            s.cymbal({ t: t + 0.4, gain: 0.05, dur: 1.2 });
            s.sparkle({ t: t + 0.5, gain: 0.04, count: 6 });
        },
        theme_switch: (s, t) => {
            bpRun(s, t, ['D5', 'G5', 'D6'], 0.05, 0.14, 0.05);
        },
    },
    music: {
        lobby: {
            bpm: 118,
            stepsPerBeat: 2,
            beatsPerBar: 4,
            bars: 4,
            gain: 0.85,
            step: (s, i) => {
                const { t, step, bar, stepDur } = i;
                const root = hz(at(BP_LOBBY_ROOTS, bar, 'G1'));
                if (step === 0 || step === 3 || step === 4 || step === 7) s.bass({ t, freq: step === 4 ? root * 2 : root, dur: stepDur * 1.4, gain: 0.24 });
                if (step === 0 || step === 4) s.drum({ t, f0: 140, f1: 60, dur: 0.16, gain: 0.16, click: 0.04 });
                if (step === 2 || step === 6) s.snare({ t, gain: 0.07 });
                s.hat({ t, gain: step % 2 ? 0.035 : 0.018, decay: 0.03 });
                bpMallet(s, t, hz(at(at(BP_LOBBY_MELODY, bar, []), step, 'G5')), stepDur * 0.9, 0.03);
            },
        },
        question: {
            bpm: 128,
            stepsPerBeat: 2,
            beatsPerBar: 4,
            bars: 4,
            tempoBoost: 1.1,
            gain: 0.8,
            step: (s, i) => {
                const { t, step, bar, stepDur, intensity } = i;
                const root = hz(at(['E1', 'E1', 'C2', 'D2'], bar, 'E1'));
                s.bass({ t, freq: step % 4 === 2 ? root * 2 : root, dur: stepDur * 0.8, gain: 0.2 });
                s.hat({ t, gain: step % 2 ? 0.035 : 0.02, decay: 0.03 });
                if (step === 1 || step === 5) bpMallet(s, t, root * 8, stepDur * 0.6, 0.022);
                if (intensity >= 0.8) {
                    if (step % 2 === 0) s.drum({ t, f0: 160, f1: 90, dur: 0.16, gain: 0.14, click: 0.1 });
                } else if (intensity >= 0.5 && (step === 0 || step === 4)) {
                    s.drum({ t, f0: 150, f1: 80, dur: 0.18, gain: 0.13, click: 0.1 });
                }
            },
            onRise: (s, t) => s.sweep({ t, dur: 5, from: 300, to: 4500, gain: 0.07, peakAt: 0.95 }),
        },
        podium: {
            bpm: 116,
            stepsPerBeat: 2,
            beatsPerBar: 4,
            bars: 4,
            gain: 0.85,
            step: (s, i) => {
                const { t, step, bar, stepDur } = i;
                const root = hz(at(BP_PODIUM_ROOTS, bar, 'C2'));
                s.bass({ t, freq: step % 2 ? root * 2 : root, dur: stepDur * 0.9, gain: 0.22 });
                if (step === 0 || step === 4) s.drum({ t, f0: 120, f1: 50, dur: 0.2, gain: 0.26 });
                if (step === 2 || step === 6) s.snare({ t, gain: 0.11 });
                if (step % 2) s.hat({ t, gain: 0.03 });
                bpMallet(s, t, hz(at(at(BP_PODIUM_MELODY, bar, []), step, 'C6')), stepDur * 0.8, 0.032);
            },
        },
    },
};

// =========================================================================== arcade_pop

/** One arcade bleep: square (or triangle) wave with a fast attack. */
function apBlip(s: Synth, t: number, freq: number, dur = 0.08, gain = 0.07, type: OscillatorType = 'square'): void {
    s.tone({ t, freq, dur, gain, type, attack: 0.002 });
}

/** Notes one after another, `gap` seconds apart. */
function apRun(s: Synth, t: number, names: string[], gap: number, dur: number, gain: number, type: OscillatorType = 'square'): void {
    names.forEach((n, i) => apBlip(s, t + i * gap, hz(n), dur, gain, type));
}

const AP_PENTA = ['C5', 'D5', 'E5', 'G5', 'A5'];
const AP_LOBBY_ROOTS = ['C2', 'A1', 'F1', 'G1'];
const AP_LOBBY_ARPS = [
    ['C5', 'E5', 'G5', 'E5'],
    ['A4', 'C5', 'E5', 'C5'],
    ['F4', 'A4', 'C5', 'A4'],
    ['G4', 'B4', 'D5', 'B4'],
];
const AP_PODIUM_ROOTS = ['F2', 'G2', 'E2', 'A2'];
const AP_PODIUM_ARPS = [
    ['F5', 'A5', 'C6', 'A5'],
    ['G5', 'B5', 'D6', 'B5'],
    ['E5', 'G5', 'C6', 'G5'],
    ['A5', 'C6', 'E6', 'C6'],
];

const arcadePop: ThemePack = {
    quietMusic: false,
    moments: {
        join: (s, t) => {
            const f = pickNote(AP_PENTA);
            apBlip(s, t, f, 0.06, 0.06);
            apBlip(s, t + 0.06, f * 1.5, 0.09, 0.05);
        },
        countdown_tick: (s, t, o) => {
            const f = semis(hz('C5'), Math.min(2, o.step) * 2);
            apBlip(s, t, f, 0.16, 0.08);
            apBlip(s, t, f / 2, 0.16, 0.06, 'triangle');
            s.drum({ t, f0: 170, f1: 90, dur: 0.1, gain: 0.12, click: 0.08 });
        },
        go: (s, t) => {
            apRun(s, t, ['C5', 'E5', 'G5', 'C6'], 0.045, 0.1, 0.07);
            apBlip(s, t + 0.18, hz('C6'), 0.4, 0.06);
            apBlip(s, t + 0.18, hz('C4'), 0.4, 0.1, 'triangle');
            s.drum({ t: t + 0.18, f0: 140, f1: 55, dur: 0.22, gain: 0.3 });
        },
        tick: (s, t) => apBlip(s, t, 1250, 0.03, 0.06, 'triangle'),
        last5_tick: (s, t) => {
            apBlip(s, t, 1480, 0.04, 0.06);
            s.drum({ t, f0: 210, f1: 150, dur: 0.05, gain: 0.07, click: 0 });
        },
        lock_in: (s, t) => {
            apBlip(s, t, hz('G5'), 0.05, 0.06);
            apBlip(s, t + 0.05, hz('D6'), 0.14, 0.06);
        },
        all_answered: (s, t) => {
            apRun(s, t, ['G5', 'B5', 'D6', 'G6'], 0.05, 0.12, 0.06);
            s.sparkle({ t: t + 0.2, gain: 0.03, count: 3 });
        },
        time_up: (s, t) => {
            s.tone({ t, freq: 1200, glideTo: 180, glideTime: 0.55, dur: 0.6, gain: 0.08, type: 'square' });
            s.tone({ t: t + 0.05, freq: 110, dur: 0.7, gain: 0.12, type: 'triangle' });
        },
        reveal: (s, t) => {
            s.snare({ t, gain: 0.16 });
            s.tone({ t, freq: 400, glideTo: 1600, glideTime: 0.22, dur: 0.24, gain: 0.05, type: 'square' });
            apBlip(s, t + 0.24, hz('E6'), 0.18, 0.05);
        },
        correct: (s, t) => {
            apRun(s, t, ['C5', 'E5', 'G5'], 0.07, 0.1, 0.07);
            apBlip(s, t + 0.21, hz('C6'), 0.45, 0.07);
            apBlip(s, t + 0.21, hz('C4'), 0.45, 0.09, 'triangle');
            s.sparkle({ t: t + 0.3, gain: 0.035, count: 4 });
        },
        wrong: (s, t) => {
            const lp = s.filter('lowpass', 900, 4);
            s.tone({ t, freq: hz('E4'), dur: 0.14, gain: 0.08, type: 'square', dest: lp });
            s.tone({ t: t + 0.16, freq: hz('C4'), glideTo: hz('A3'), glideTime: 0.3, dur: 0.32, gain: 0.08, type: 'square', dest: lp });
        },
        no_answer: (s, t) => {
            s.tone({ t, freq: hz('G4'), glideTo: hz('D4'), glideTime: 0.3, dur: 0.34, gain: 0.08, type: 'triangle' });
        },
        streak: (s, t, o) => {
            const n = Math.min(6, Math.max(2, Math.round(o.intensity)));
            apRun(s, t, ['C5', 'D5', 'E5', 'G5', 'A5', 'C6'].slice(0, n), 0.05, 0.08, 0.055);
            if (n >= 3) {
                apBlip(s, t + n * 0.05, hz('G5'), 0.3, 0.05);
                apBlip(s, t + n * 0.05, hz('C5'), 0.3, 0.05);
            }
        },
        rank_up: (s, t) => {
            s.tone({ t, freq: 500, glideTo: 2000, glideTime: 0.25, dur: 0.26, gain: 0.05, type: 'square' });
            apBlip(s, t + 0.26, hz('A5'), 0.16, 0.05);
        },
        scoreboard: (s, t) => {
            s.sweep({ t, dur: 0.4, from: 700, to: 2600, gain: 0.07, peakAt: 0.5 });
            [0.42, 0.52, 0.62].forEach((dt, i) => apBlip(s, t + dt, hz(['E5', 'G5', 'C6'][i] ?? 'C6'), 0.06, 0.05));
        },
        podium_roll: (s, t) => {
            s.roll({ t, dur: 3, rate0: 8, rate1: 30, gain: 0.26, hit: (at2, g) => apBlip(s, at2, 220, 0.03, g * 0.3, 'square') });
        },
        podium_hit_3: (s, t) => {
            apRun(s, t, ['A4', 'C5', 'E5'], 0.04, 0.3, 0.05);
            s.drum({ t, f0: 130, f1: 55, dur: 0.24, gain: 0.28 });
        },
        podium_hit_2: (s, t) => {
            apRun(s, t, ['B4', 'D5', 'G5'], 0.04, 0.2, 0.05);
            apRun(s, t + 0.24, ['C5', 'E5', 'A5'], 0.04, 0.4, 0.055);
            s.drum({ t: t + 0.24, f0: 130, f1: 55, dur: 0.24, gain: 0.3 });
        },
        podium_hit_1: (s, t) => {
            apRun(s, t, ['C5', 'E5', 'G5', 'C6', 'E6', 'G6'], 0.06, 0.12, 0.06);
            apBlip(s, t + 0.4, hz('C6'), 0.9, 0.06);
            apBlip(s, t + 0.4, hz('G5'), 0.9, 0.05);
            apBlip(s, t + 0.4, hz('C3'), 0.9, 0.12, 'triangle');
            s.drum({ t: t + 0.4, f0: 130, f1: 50, dur: 0.3, gain: 0.34 });
            s.cymbal({ t: t + 0.4, gain: 0.05, dur: 1.2 });
            s.sparkle({ t: t + 0.5, gain: 0.04, count: 6 });
        },
        theme_switch: (s, t) => {
            s.tone({ t, freq: 600, glideTo: 2400, glideTime: 0.2, dur: 0.22, gain: 0.05, type: 'square' });
            apBlip(s, t + 0.22, hz('G6'), 0.12, 0.04);
        },
    },
    music: {
        lobby: {
            bpm: 126,
            stepsPerBeat: 2,
            beatsPerBar: 4,
            bars: 4,
            gain: 0.85,
            step: (s, i) => {
                const { t, step, bar, stepDur } = i;
                const root = hz(at(AP_LOBBY_ROOTS, bar, 'C2'));
                if (step % 2 === 0) s.bass({ t, freq: step === 4 ? root * 2 : root, dur: stepDur * 1.6, gain: 0.26 });
                if (step % 2 === 1) s.hat({ t, gain: 0.04, decay: 0.03 });
                apBlip(s, t, hz(at(at(AP_LOBBY_ARPS, bar, []), step, 'C5')), stepDur * 0.7, 0.028);
                if (step === 4) s.drum({ t, f0: 150, f1: 80, dur: 0.12, gain: 0.12, click: 0.05 });
            },
        },
        question: {
            bpm: 132,
            stepsPerBeat: 2,
            beatsPerBar: 4,
            bars: 4,
            tempoBoost: 1.1,
            gain: 0.8,
            step: (s, i) => {
                const { t, step, bar, stepDur, intensity } = i;
                const root = hz(at(['A1', 'A1', 'F1', 'G1'], bar, 'A1'));
                s.bass({ t, freq: step % 4 === 3 ? root * 2 : root, dur: stepDur * 0.9, gain: 0.22 });
                s.hat({ t, gain: step % 2 ? 0.04 : 0.022, decay: 0.03 });
                if (step === 2 || step === 6) apBlip(s, t, root * 8, stepDur * 0.5, 0.022);
                if (intensity >= 0.8) {
                    if (step % 2 === 0) s.drum({ t, f0: 170, f1: 100, dur: 0.18, gain: 0.14, click: 0.12 });
                } else if (intensity >= 0.5 && (step === 0 || step === 4)) {
                    s.drum({ t, f0: 150, f1: 90, dur: 0.2, gain: 0.13, click: 0.12 });
                }
            },
            onRise: (s, t) => s.sweep({ t, dur: 5, from: 300, to: 5000, gain: 0.08, peakAt: 0.95 }),
        },
        podium: {
            bpm: 120,
            stepsPerBeat: 2,
            beatsPerBar: 4,
            bars: 4,
            gain: 0.85,
            step: (s, i) => {
                const { t, step, bar, stepDur } = i;
                const root = hz(at(AP_PODIUM_ROOTS, bar, 'F2'));
                s.bass({ t, freq: step % 2 ? root * 2 : root, dur: stepDur * 0.9, gain: 0.22 });
                if (step === 0 || step === 4) s.drum({ t, f0: 120, f1: 50, dur: 0.2, gain: 0.28 });
                if (step === 2 || step === 6) s.snare({ t, gain: 0.12 });
                if (step % 2) s.hat({ t, gain: 0.035 });
                apBlip(s, t, hz(at(at(AP_PODIUM_ARPS, bar, []), step, 'C6')), stepDur * 0.6, 0.03);
            },
        },
    },
};

// =========================================================================== prime_time

const PT_PENTA = ['F5', 'G5', 'A5', 'C6', 'D6'];

const PT_LOBBY_BASS = [
    ['F2', 'A2', 'C3', 'C#3'],
    ['D3', 'A2', 'F2', 'F#2'],
    ['G2', 'A#2', 'D3', 'C#3'],
    ['C3', 'E2', 'G2', 'E2'],
];
const PT_LOBBY_STABS = [
    ['A3', 'C4', 'F4'],
    ['A3', 'D4', 'F4'],
    ['A#3', 'D4', 'G4'],
    ['A#3', 'E4', 'G4'],
];

const PT_PODIUM_ROOTS = ['F2', 'A#1', 'C2', 'F2'];
const PT_PODIUM_STABS = [
    ['A3', 'C4', 'F4'],
    ['A#3', 'D4', 'F4'],
    ['G3', 'C4', 'E4'],
    ['A3', 'C4', 'F4'],
];

function ptFanfare(s: Synth, t: number): void {
    const lead: [string, number, number][] = [
        ['C5', 0, 0.14],
        ['C5', 0.16, 0.12],
        ['F5', 0.3, 0.38],
        ['A5', 0.72, 0.16],
        ['A#5', 0.9, 0.16],
        ['A5', 1.08, 0.18],
        ['G5', 1.3, 0.16],
        ['E5', 1.48, 0.16],
        ['C5', 1.66, 0.18],
        ['F5', 1.9, 1.1],
    ];
    for (const [n, dt, d] of lead) s.brass({ t: t + dt, freqs: [hz(n)], dur: d, gain: 0.22, bright: 1.2 });
    s.brass({ t, freqs: H(['F3', 'A3', 'C4']), dur: 0.6, gain: 0.16 });
    s.brass({ t: t + 0.72, freqs: H(['F3', 'A#3', 'D4']), dur: 0.55, gain: 0.15 });
    s.brass({ t: t + 1.3, freqs: H(['E3', 'G3', 'C4']), dur: 0.55, gain: 0.15 });
    s.brass({ t: t + 1.9, freqs: H(['F3', 'A3', 'C4', 'F4']), dur: 1.2, gain: 0.2 });
    s.drum({ t, f0: 120, f1: 50, dur: 0.25, gain: 0.35 });
    s.drum({ t: t + 1.9, f0: 120, f1: 50, dur: 0.3, gain: 0.4 });
    s.cymbal({ t: t + 1.9, gain: 0.1 });
}

const primeTime: ThemePack = {
    quietMusic: false,
    moments: {
        join: (s, t) => {
            const f = pickNote(PT_PENTA);
            s.tone({ t, freq: f * 0.75, glideTo: f, glideTime: 0.04, dur: 0.16, gain: 0.2 });
            s.tone({ t: t + 0.03, freq: f * 2, dur: 0.07, gain: 0.04 });
        },
        countdown_tick: (s, t, o) => {
            const root = semis(hz('C4'), Math.min(2, o.step) * 2);
            s.brass({ t, freqs: [root, semis(root, 7)], dur: 0.24, gain: 0.26 });
            s.drum({ t, f0: 150, f1: 90, dur: 0.12, gain: 0.12, click: 0.1 });
        },
        go: (s, t) => {
            s.brass({ t, freqs: H(['F3', 'A3', 'C4', 'F4']), dur: 0.55, gain: 0.3, bright: 1.2 });
            s.drum({ t, f0: 120, f1: 50, dur: 0.25, gain: 0.35 });
            s.cymbal({ t, gain: 0.07, dur: 1.2 });
        },
        tick: (s, t) => s.woodblock({ t, freq: 1100, gain: 0.2 }),
        last5_tick: (s, t) => {
            s.woodblock({ t, freq: 1350, gain: 0.26 });
            s.drum({ t, f0: 200, f1: 150, dur: 0.06, gain: 0.08, click: 0 });
        },
        lock_in: (s, t) => {
            s.tone({ t, freq: 660, dur: 0.07, gain: 0.12, type: 'triangle' });
            s.tone({ t: t + 0.06, freq: 990, dur: 0.12, gain: 0.12, type: 'triangle' });
        },
        all_answered: (s, t) => {
            H(['F5', 'A5', 'C6']).forEach((f, i) => s.bell({ t: t + i * 0.08, freq: f, dur: 0.8, gain: 0.12 }));
            s.sweep({ t, dur: 0.45, from: 600, to: 4000, gain: 0.06, peakAt: 0.8 });
        },
        time_up: (s, t) => {
            s.sweep({ t, dur: 0.5, from: 3000, to: 300, gain: 0.16, peakAt: 0.2 });
            s.fm({ t: t + 0.05, freq: 110, ratio: 1.4, index: 6, dur: s.res.lite ? 1.4 : 2.4, gain: 0.26 });
        },
        reveal: (s, t) => {
            s.snare({ t, gain: 0.14 });
            s.snare({ t: t + 0.03, gain: 0.2 });
            s.tone({ t: t + 0.04, freq: 1200, glideTo: 2400, dur: 0.3, gain: 0.05 });
            s.bell({ t: t + 0.06, freq: hz('C6'), dur: 0.9, gain: 0.1 });
        },
        correct: (s, t) => {
            s.bell({ t, freq: hz('C5'), dur: 1.0, gain: 0.22 });
            s.bell({ t: t + 0.11, freq: hz('G5'), dur: 1.1, gain: 0.22 });
            s.tone({ t: t + 0.2, freq: 2000, glideTo: 4000, dur: 0.25, gain: 0.04 });
            s.sparkle({ t: t + 0.22, gain: 0.04, count: 4 });
        },
        wrong: (s, t) => {
            const lp = s.ctx.createBiquadFilter();
            lp.type = 'lowpass';
            lp.Q.value = 6;
            lp.frequency.setValueAtTime(1200, t);
            lp.frequency.exponentialRampToValueAtTime(300, t + 0.35);
            lp.connect(s.out);
            s.tone({ t, freq: hz('D#4'), glideTo: hz('C#4'), glideTime: 0.35, dur: 0.38, gain: 0.13, type: 'sawtooth', dest: lp });
        },
        no_answer: (s, t) => {
            s.tone({ t, freq: hz('A4'), glideTo: hz('F4'), glideTime: 0.3, dur: 0.4, gain: 0.09, type: 'triangle' });
        },
        streak: (s, t, o) => {
            const n = Math.min(5, Math.max(2, Math.round(o.intensity)));
            H(['C5', 'D5', 'F5', 'G5', 'A5']).slice(0, n).forEach((f, i) => s.bell({ t: t + i * 0.06, freq: f, dur: 0.6, gain: 0.1 }));
            if (n >= 3) s.brass({ t: t + n * 0.06, freqs: H(['A4', 'C5', 'F5']), dur: 0.3, gain: 0.14 });
            s.sparkle({ t: t + n * 0.06, gain: 0.04 });
        },
        rank_up: (s, t) => {
            s.sweep({ t, dur: 0.35, from: 400, to: 3000, gain: 0.08, peakAt: 0.8 });
            s.bell({ t: t + 0.25, freq: hz('A5'), dur: 0.7, gain: 0.12 });
        },
        scoreboard: (s, t) => {
            s.sweep({ t, dur: 0.45, from: 800, to: 2600, gain: 0.08, peakAt: 0.5 });
            [0.5, 0.62, 0.74].forEach((dt) => s.woodblock({ t: t + dt, freq: 1500, gain: 0.06 }));
        },
        podium_roll: (s, t) => {
            s.roll({ t, dur: 3, rate0: 8, rate1: 32, gain: 0.32, hit: (at2, g) => s.noise({ t: at2, dur: 0.06, gain: g, type: 'bandpass', freq: 1800, q: 0.9 }) });
        },
        podium_hit_3: (s, t) => {
            s.brass({ t, freqs: H(['A3', 'C4', 'F4']), dur: 0.5, gain: 0.25 });
            s.drum({ t, f0: 120, f1: 50, dur: 0.25, gain: 0.3 });
            s.cymbal({ t, gain: 0.05, dur: 1 });
        },
        podium_hit_2: (s, t) => {
            s.brass({ t, freqs: H(['A#3', 'D4', 'F4']), dur: 0.22, gain: 0.25 });
            s.brass({ t: t + 0.26, freqs: H(['C4', 'E4', 'G4']), dur: 0.55, gain: 0.27 });
            s.drum({ t: t + 0.26, f0: 120, f1: 50, dur: 0.25, gain: 0.32 });
            s.cymbal({ t: t + 0.26, gain: 0.07, dur: 1.4 });
        },
        podium_hit_1: (s, t) => ptFanfare(s, t),
        theme_switch: (s, t) => {
            s.sweep({ t, dur: 0.3, from: 500, to: 3500, gain: 0.07, peakAt: 0.7 });
            s.fm({ t: t + 0.2, freq: 2093, ratio: 2, index: 1, dur: 0.4, gain: 0.08 });
        },
    },
    music: {
        lobby: {
            bpm: 112,
            stepsPerBeat: 2,
            beatsPerBar: 4,
            bars: 4,
            swing: 0.32,
            gain: 0.9,
            step: (s, i) => {
                const { t, step, bar, stepDur } = i;
                if (step % 2 === 0) {
                    const n = at(at(PT_LOBBY_BASS, bar, []), step / 2, 'F2');
                    s.bass({ t, freq: hz(n), dur: stepDur * 1.8, gain: 0.3 });
                }
                s.hat({ t, gain: step % 2 ? 0.05 : 0.028, decay: 0.04 });
                if (step === 2 || step === 6) s.brass({ t, freqs: H(at(PT_LOBBY_STABS, bar, [])), dur: 0.16, gain: 0.1 });
                if (bar === 3 && (step === 5 || step === 7)) s.bell({ t, freq: hz(step === 5 ? 'A5' : 'C6'), dur: 0.6, gain: 0.04 });
            },
        },
        question: {
            bpm: 120,
            stepsPerBeat: 2,
            beatsPerBar: 4,
            bars: 4,
            tempoBoost: 1.08,
            gain: 0.85,
            step: (s, i) => {
                const { t, step, bar, stepDur, intensity } = i;
                const root = hz(at(['D2', 'D2', 'A#1', 'A1'], bar, 'D2'));
                if (step === 0 || step === 3 || step === 6) s.bass({ t, freq: step === 3 ? root * 2 : root, dur: stepDur * 1.4, gain: 0.28 });
                s.hat({ t, gain: step % 2 ? 0.045 : 0.025, decay: 0.035 });
                if (intensity >= 0.8) {
                    if (step % 2 === 0) s.drum({ t, f0: 160, f1: 100, dur: 0.22, gain: 0.15, click: 0.15 });
                } else if (intensity >= 0.5 && (step === 0 || step === 4)) {
                    s.drum({ t, f0: 140, f1: 90, dur: 0.25, gain: 0.14, click: 0.15 });
                }
            },
            onRise: (s, t) => s.sweep({ t, dur: 5, from: 300, to: 6000, gain: 0.1, peakAt: 0.95 }),
        },
        podium: {
            bpm: 120,
            stepsPerBeat: 2,
            beatsPerBar: 4,
            bars: 4,
            gain: 0.85,
            step: (s, i) => {
                const { t, step, bar, stepDur } = i;
                const root = hz(at(PT_PODIUM_ROOTS, bar, 'F2'));
                s.bass({ t, freq: step % 2 ? root * 2 : root, dur: stepDur * 0.9, gain: 0.22 });
                if (step === 0 || step === 4 || (bar === 3 && step === 3)) s.drum({ t, f0: 110, f1: 50, dur: 0.2, gain: 0.3 });
                if (step === 2 || step === 6) s.snare({ t, gain: 0.14 });
                if (step % 2) s.hat({ t, gain: 0.04 });
                if (step === 0 || step === 3) s.brass({ t, freqs: H(at(PT_PODIUM_STABS, bar, [])), dur: 0.18, gain: 0.1 });
                if (bar === 0 && step % 2 === 0) s.bell({ t, freq: hz(at(['C5', 'F5', 'A5', 'C6'], step / 2, 'C5')), dur: 0.7, gain: 0.045 });
            },
        },
    },
};

// =========================================================================== boundary_night

function bnLow(s: Synth, t: number, gain = 0.4): void {
    s.drum({ t, f0: 75, f1: 50, dur: 0.18, gain, click: 0.3, clickFreq: 400 });
}

function bnHigh(s: Synth, t: number, gain = 0.22): void {
    s.noise({ t, dur: 0.06, gain, type: 'bandpass', freq: 1300, q: 4 });
    s.tone({ t, freq: 820, dur: 0.03, gain: gain * 0.3, attack: 0.001 });
}

const BN_PATTERNS: { low: number[]; high: number[]; ghost: number[] }[] = [
    { low: [0, 6, 10], high: [2, 4, 7, 8, 12, 14], ghost: [11, 15] },
    { low: [0, 6, 9, 12], high: [2, 4, 7, 10, 14], ghost: [3, 15] },
    { low: [0, 6, 10], high: [2, 4, 7, 8, 12, 14], ghost: [11, 15] },
    { low: [0, 6, 8, 12, 13], high: [2, 4, 7, 10, 11, 14, 15], ghost: [] },
];

function bnGroove(s: Synth, t: number, step: number, bar: number, level: number): void {
    const p = at(BN_PATTERNS, bar, { low: [], high: [], ghost: [] });
    if (p.low.includes(step)) bnLow(s, t, 0.36 * level);
    if (p.high.includes(step)) bnHigh(s, t, 0.18 * level);
    if (p.ghost.includes(step)) bnHigh(s, t, 0.07 * level);
}

function bnCrowdStart(level: number): (env: MusicEnv, t: number) => () => void {
    return (env, t) => {
        const bed = noiseBed(env, t, {
            pink: true,
            type: 'lowpass',
            freq: 900,
            gain: level,
            lfos: [
                [0.13, level * 0.35],
                [0.29, level * 0.2],
            ],
        });
        env.state.bed = bed.gain;
        env.state.bedLevel = level;
        return bed.stop;
    };
}

function bnSwellOn(moment: GameMoment, t: number, env: MusicEnv): void {
    if (moment === 'reveal' || moment === 'correct' || moment === 'all_answered' || moment.startsWith('podium_hit')) {
        swell(env, t, 2, 1.2);
    }
}

function bnFlaps(s: Synth, t: number, n: number, dur: number): void {
    for (let i = 0; i < n; i++) {
        const at2 = t + (dur * i) / n + Math.random() * 0.01;
        s.noise({ t: at2, dur: 0.008, gain: 0.08 + Math.random() * 0.04, type: 'bandpass', freq: 3500, q: 2 });
    }
    s.tone({ t: t + dur + 0.02, freq: 420, dur: 0.05, gain: 0.08, attack: 0.001 });
}

const boundaryNight: ThemePack = {
    quietMusic: false,
    moments: {
        join: (s, t) => {
            bnHigh(s, t, 0.16);
            bnHigh(s, t + 0.09, 0.2);
        },
        countdown_tick: (s, t, o) => {
            const step = Math.min(2, o.step);
            s.drum({ t, f0: 75 + step * 10, f1: 50 + step * 8, dur: 0.2, gain: 0.42 });
            bnHigh(s, t + 0.005, 0.12);
        },
        go: (s, t) => {
            bnLow(s, t, 0.42);
            bnHigh(s, t + 0.07, 0.2);
            bnHigh(s, t + 0.14, 0.2);
            bnLow(s, t + 0.21, 0.45);
            s.cheer({ t: t + 0.1, dur: 0.7, gain: 0.12 });
        },
        tick: (s, t) => s.tap({ t, freq: 1600, gain: 0.18 }),
        last5_tick: (s, t) => {
            s.tap({ t, freq: 1700, gain: 0.24 });
            bnLow(s, t, 0.16);
        },
        lock_in: (s, t) => s.thock({ t, gain: 0.22 }),
        all_answered: (s, t) => {
            bnLow(s, t, 0.35);
            bnHigh(s, t + 0.1, 0.2);
            s.cheer({ t: t + 0.05, dur: 0.8, gain: 0.12 });
        },
        time_up: (s, t) => {
            s.horn({ t, freq: hz('G3'), dur: 0.55, gain: 0.14 });
            bnLow(s, t, 0.35);
        },
        reveal: (s, t) => {
            for (let i = 0; i < 6; i++) bnHigh(s, t + i * 0.05, 0.08 + i * 0.025);
            s.thock({ t: t + 0.32, gain: 0.28 });
        },
        correct: (s, t) => {
            s.thock({ t, gain: 0.32 });
            s.cheer({ t: t + 0.06, dur: 0.85, gain: 0.15 });
        },
        wrong: (s, t) => s.ooh({ t, dur: 0.7, gain: 0.09 }),
        no_answer: (s, t) => {
            bnLow(s, t, 0.18);
            s.ooh({ t: t + 0.05, dur: 0.5, gain: 0.05 });
        },
        streak: (s, t, o) => {
            const n = Math.round(o.intensity);
            s.horn({ t, freq: hz('G4'), dur: 0.16, gain: 0.12 });
            s.horn({ t: t + 0.2, freq: hz('C5'), dur: n >= 4 ? 0.16 : 0.32, gain: 0.12 });
            if (n >= 4) s.horn({ t: t + 0.4, freq: hz('E5'), dur: 0.32, gain: 0.12 });
            s.cheer({ t: t + 0.1, dur: 0.6, gain: 0.1 });
        },
        rank_up: (s, t) => {
            s.tone({ t, freq: 900, glideTo: 1800, glideTime: 0.22, dur: 0.26, gain: 0.07, type: 'triangle' });
            s.thock({ t: t + 0.24, gain: 0.2 });
        },
        scoreboard: (s, t) => bnFlaps(s, t, 22, 0.45),
        podium_roll: (s, t) => {
            s.roll({ t, dur: 3, rate0: 6, rate1: 24, gain: 0.3, hit: (at2, g) => bnHigh(s, at2, g) });
            s.sweep({ t, dur: 3.1, from: 400, to: 2200, gain: 0.08, peakAt: 0.95, pink: true });
        },
        podium_hit_3: (s, t) => {
            s.horn({ t, freq: hz('C4'), dur: 0.5, gain: 0.15 });
            bnLow(s, t, 0.4);
            s.cheer({ t, dur: 0.7, gain: 0.1 });
        },
        podium_hit_2: (s, t) => {
            s.horn({ t, freq: hz('G4'), dur: 0.2, gain: 0.15 });
            s.horn({ t: t + 0.24, freq: hz('C5'), dur: 0.45, gain: 0.15 });
            bnLow(s, t + 0.24, 0.42);
            s.cheer({ t: t + 0.2, dur: 0.9, gain: 0.12 });
        },
        podium_hit_1: (s, t) => {
            const call: [string, number, number][] = [
                ['G4', 0, 0.18],
                ['C5', 0.22, 0.18],
                ['E5', 0.44, 0.65],
            ];
            for (const [n, dt, d] of call) {
                s.horn({ t: t + dt, freq: hz(n), dur: d, gain: 0.15 });
                s.horn({ t: t + dt, freq: hz(n) / 2, dur: d, gain: 0.07 });
            }
            bnLow(s, t, 0.42);
            bnLow(s, t + 0.44, 0.45);
            bnHigh(s, t + 0.55, 0.2);
            s.cheer({ t: t + 0.35, dur: 1.6, gain: 0.16 });
        },
        theme_switch: (s, t) => {
            bnFlaps(s, t, 12, 0.25);
            s.horn({ t: t + 0.3, freq: hz('C5'), dur: 0.15, gain: 0.08 });
        },
    },
    music: {
        lobby: {
            bpm: 96,
            stepsPerBeat: 4,
            beatsPerBar: 4,
            bars: 4,
            gain: 0.9,
            start: bnCrowdStart(0.045),
            step: (s, i) => {
                bnGroove(s, i.t, i.step, i.bar, 1);
                if (i.bar === 3 && i.step === 8) {
                    s.horn({ t: i.t, freq: hz('C5'), dur: 0.2, gain: 0.06 });
                    s.horn({ t: i.t + 0.22, freq: hz('G4'), dur: 0.35, gain: 0.06 });
                }
            },
            onMoment: bnSwellOn,
        },
        question: {
            bpm: 96,
            stepsPerBeat: 4,
            beatsPerBar: 4,
            bars: 2,
            tempoBoost: 1.08,
            gain: 0.85,
            start: bnCrowdStart(0.03),
            step: (s, i) => {
                const { t, step, bar, intensity } = i;
                if (intensity >= 0.8) {
                    bnGroove(s, t, step, bar * 2, 0.9);
                    return;
                }
                if (step === 0 || step === 8) bnLow(s, t, 0.3);
                if (step === 4 || step === 12) bnHigh(s, t, 0.12);
                if (intensity >= 0.5) {
                    if (step === 6) bnLow(s, t, 0.2);
                    if (step === 10 || step === 14) bnHigh(s, t, 0.1);
                }
            },
            onRise: (s, t) => s.sweep({ t, dur: 5, from: 500, to: 2500, gain: 0.1, peakAt: 0.95, pink: true }),
            onMoment: bnSwellOn,
        },
        podium: {
            bpm: 104,
            stepsPerBeat: 4,
            beatsPerBar: 4,
            bars: 2,
            gain: 0.9,
            start: bnCrowdStart(0.06),
            step: (s, i) => {
                const { t, step, bar } = i;
                bnGroove(s, t, step, 1, 1.1);
                if (bar === 1 && step >= 12) bnHigh(s, t, 0.1);
                if (bar === 1 && step === 0) {
                    s.horn({ t, freq: hz('C5'), dur: 0.14, gain: 0.07 });
                    s.horn({ t: t + 0.16, freq: hz('E5'), dur: 0.14, gain: 0.07 });
                    s.horn({ t: t + 0.32, freq: hz('G5'), dur: 0.3, gain: 0.07 });
                }
            },
            onMoment: bnSwellOn,
        },
    },
};

// =========================================================================== utsav_lights
// Tonic Sa = C#. Major pentatonic Sa Re Ga Pa Dha = C# D# F G# A#.

const UL_PENTA_HI = ['C#6', 'D#6', 'F6', 'G#6', 'A#6'];

function ulBell(s: Synth, t: number, freq: number, gain = 0.12, dur = 0.9, dest?: AudioNode): void {
    s.fm({ t, freq, ratio: 2.01, index: 1.4, dur: dur * (s.res.lite ? 0.7 : 1), gain, dest });
}

function ulLow(s: Synth, t: number, gain = 0.3): void {
    s.drum({ t, f0: 110, f1: 70, dur: 0.22, gain, click: 0.2, clickFreq: 600 });
}

function ulHigh(s: Synth, t: number, gain = 0.14): void {
    s.noise({ t, dur: 0.05, gain, type: 'bandpass', freq: 1800, q: 3 });
}

function ulDroneStart(env: MusicEnv, t: number): () => void {
    const ctx = env.res.ctx;
    const jawari = ctx.createBiquadFilter();
    jawari.type = 'lowpass';
    jawari.frequency.value = 1900;
    jawari.Q.value = 5;
    const lfo = ctx.createOscillator();
    const lg = ctx.createGain();
    lfo.frequency.value = 0.13;
    lg.gain.value = 700;
    lfo.connect(lg);
    lg.connect(jawari.frequency);
    jawari.connect(env.out);
    lfo.start(t);
    env.state.voice = jawari;
    return () => {
        try {
            lfo.stop();
        } catch {
            /* stopped */
        }
        jawari.disconnect();
    };
}

/** Tanpura-like cycle over one 6-step bar: Pa, Sa, Sa, low Sa. */
function ulDrone(s: Synth, i: StepInfo, env: MusicEnv, gain: number): void {
    const dest = env.state.voice ?? s.out;
    const map: Record<number, string> = { 0: 'G#2', 2: 'C#3', 3: 'C#3', 5: 'C#2' };
    const n = map[i.step];
    if (n) s.pluck({ t: i.t, freq: hz(n), dur: 2.2, gain, bright: 0.8, dest });
}

function ulReed(s: Synth, t: number, notes: [string, number][], gain = 0.11): number {
    let dt = 0;
    for (const [n, d] of notes) {
        s.reed({ t: t + dt, freq: hz(n), dur: d * 0.95, gain });
        dt += d;
    }
    return dt;
}

const utsavLights: ThemePack = {
    quietMusic: false,
    moments: {
        join: (s, t) => ulBell(s, t, pickNote(UL_PENTA_HI), 0.12, 0.5),
        countdown_tick: (s, t, o) => {
            const step = Math.min(2, o.step);
            s.drum({ t, f0: 100 + step * 10, f1: 70, dur: 0.22, gain: 0.32 });
            ulBell(s, t, hz(at(['C#5', 'D#5', 'F5'], step, 'C#5')), 0.1, 0.6);
        },
        go: (s, t) => {
            const echo = s.echo(0.2, 0.32, 0.28);
            H(['C#5', 'F5', 'G#5', 'C#6']).forEach((f, i) => ulBell(s, t + i * 0.02, f, 0.1, 1.2, echo));
            ulLow(s, t, 0.32);
            ulHigh(s, t + 0.1, 0.14);
        },
        tick: (s, t) => ulBell(s, t, 1800, 0.08, 0.15),
        last5_tick: (s, t) => {
            ulBell(s, t, 2100, 0.1, 0.18);
            ulHigh(s, t, 0.08);
        },
        lock_in: (s, t) => {
            s.pluck({ t, freq: hz('G#4'), dur: 0.8, gain: 0.2 });
            s.pluck({ t: t + 0.07, freq: hz('C#5'), dur: 0.9, gain: 0.2 });
        },
        all_answered: (s, t) => {
            const echo = s.echo(0.18, 0.3, 0.25);
            H(['C#5', 'D#5', 'F5', 'G#5']).forEach((f, i) => ulBell(s, t + i * 0.07, f, 0.1, 0.9, echo));
        },
        time_up: (s, t) => {
            s.tone({ t, freq: 90, glideTo: 60, glideTime: 0.3, dur: 0.32, gain: 0.3 });
            const echo = s.echo(0.22, 0.3, 0.25);
            ulBell(s, t + 0.05, hz('G#5'), 0.1, 0.8, echo);
            ulBell(s, t + 0.25, hz('C#5'), 0.1, 1.1, echo);
        },
        reveal: (s, t) => {
            s.crackle({ t, dur: 0.4, count: 14, gain: 0.06 });
            ulBell(s, t + 0.35, hz('A#5'), 0.12, 1);
        },
        correct: (s, t) => {
            const echo = s.echo(0.18, 0.35, 0.3);
            H(['F5', 'G#5', 'C#6']).forEach((f, i) => ulBell(s, t + i * 0.1, f, 0.16, 1.1, echo));
        },
        wrong: (s, t) => {
            s.tone({ t, freq: 90, glideTo: 62, glideTime: 0.3, dur: 0.32, gain: 0.17 });
            s.noise({ t, dur: 0.04, gain: 0.05, type: 'lowpass', freq: 400 });
        },
        no_answer: (s, t) => {
            s.tone({ t, freq: 86, glideTo: 62, glideTime: 0.3, dur: 0.3, gain: 0.12 });
            s.pluck({ t: t + 0.05, freq: hz('C#3'), dur: 0.9, gain: 0.1 });
        },
        streak: (s, t, o) => {
            const n = Math.min(5, Math.max(2, Math.round(o.intensity)));
            const echo = s.echo(0.16, 0.3, 0.25);
            H(['C#5', 'D#5', 'F5', 'G#5', 'A#5']).slice(0, n).forEach((f, i) => ulBell(s, t + i * 0.08, f, 0.1, 0.8, echo));
        },
        rank_up: (s, t) => {
            H(['C#5', 'D#5', 'F5', 'G#5']).forEach((f, i) => s.pluck({ t: t + i * 0.05, freq: f, dur: 0.8, gain: 0.14 }));
        },
        scoreboard: (s, t) => {
            H(['G#4', 'A#4', 'C#5', 'D#5', 'F5', 'G#5']).forEach((f, i) => s.pluck({ t: t + i * 0.04, freq: f, dur: 0.7, gain: 0.1 }));
            ulBell(s, t + 0.3, hz('C#6'), 0.07, 0.8);
        },
        podium_roll: (s, t) => {
            s.crackle({ t, dur: 3, count: 50, gain: 0.07 });
            s.roll({ t, dur: 3, rate0: 4, rate1: 16, gain: 0.28, hit: (at2, g) => ulLow(s, at2, g) });
        },
        podium_hit_3: (s, t) => {
            const d = ulReed(s, t, [
                ['C#5', 0.18],
                ['D#5', 0.32],
            ]);
            ulBell(s, t + d, hz('G#5'), 0.1, 1);
        },
        podium_hit_2: (s, t) => {
            const d = ulReed(s, t, [
                ['F5', 0.18],
                ['D#5', 0.18],
                ['F5', 0.36],
            ]);
            ulBell(s, t + d, hz('C#6'), 0.1, 1);
            ulLow(s, t, 0.28);
        },
        podium_hit_1: (s, t) => {
            const d = ulReed(s, t, [
                ['C#5', 0.15],
                ['F5', 0.15],
                ['G#5', 0.3],
                ['A#5', 0.15],
                ['G#5', 0.15],
                ['F5', 0.3],
                ['G#5', 0.6],
            ]);
            const echo = s.echo(0.2, 0.35, 0.3);
            H(['C#5', 'F5', 'G#5', 'C#6', 'F6']).forEach((f, i) => ulBell(s, t + d - 0.3 + i * 0.03, f, 0.1, 1.4, echo));
            ulLow(s, t, 0.3);
            ulLow(s, t + d - 0.3, 0.35);
            s.crackle({ t: t + d - 0.3, dur: 1.2, count: 24, gain: 0.06 });
        },
        theme_switch: (s, t) => {
            H(['G#5', 'A#5', 'C#6', 'D#6']).forEach((f, i) => ulBell(s, t + i * 0.05, f, 0.07, 0.6));
        },
    },
    music: {
        lobby: {
            bpm: 100,
            stepsPerBeat: 3,
            beatsPerBar: 2,
            bars: 4,
            gain: 0.9,
            start: ulDroneStart,
            step: (s, i, env) => {
                const { t, step, bar } = i;
                ulDrone(s, i, env, 0.12);
                if (bar === 3) {
                    if (step === 3 || step === 4) ulLow(s, t, 0.2);
                    if (step === 5) ulHigh(s, t, 0.16);
                } else {
                    if (step === 0) ulLow(s, t, 0.28);
                    if (step === 3) ulLow(s, t, 0.14);
                    if (step === 2 || step === 4 || step === 5) ulHigh(s, t, step === 4 ? 0.06 : 0.12);
                }
                if (bar === 2) {
                    const map: Record<number, string> = { 0: 'F4', 2: 'G#4', 3: 'A#4', 5: 'G#4' };
                    const n = map[step];
                    if (n) ulBell(s, t, hz(n), 0.05, 0.9);
                }
            },
        },
        question: {
            bpm: 100,
            stepsPerBeat: 3,
            beatsPerBar: 2,
            bars: 2,
            tempoBoost: 1.08,
            gain: 0.85,
            start: ulDroneStart,
            step: (s, i, env) => {
                const { t, step, bar, intensity } = i;
                ulDrone(s, i, env, 0.09);
                if (bar === 0 && step === 0) ulBell(s, t, hz('C#5'), 0.03, 0.8);
                if (intensity >= 0.5 && (step === 2 || step === 5)) ulHigh(s, t, 0.08);
                if (intensity >= 0.8 && step === 0) ulLow(s, t, 0.2);
            },
            onRise: (s, t) => {
                s.crackle({ t, dur: 5, count: 40, gain: 0.05 });
                s.sweep({ t, dur: 5, from: 400, to: 4000, gain: 0.06, peakAt: 0.95 });
            },
        },
        podium: {
            bpm: 104,
            stepsPerBeat: 3,
            beatsPerBar: 2,
            bars: 4,
            gain: 0.9,
            start: ulDroneStart,
            step: (s, i, env) => {
                const { t, step, bar } = i;
                ulDrone(s, i, env, 0.1);
                if (step === 0) ulLow(s, t, 0.3);
                if (step === 3) ulLow(s, t, 0.18);
                if (step === 2 || step === 4 || step === 5) ulHigh(s, t, 0.12);
                if ((bar === 0 || bar === 2) && step === 0) {
                    const phrase: [string, number][] =
                        bar === 0
                            ? [
                                  ['C#5', 0.2],
                                  ['D#5', 0.2],
                                  ['F5', 0.4],
                                  ['D#5', 0.2],
                              ]
                            : [
                                  ['F5', 0.2],
                                  ['G#5', 0.2],
                                  ['A#5', 0.4],
                                  ['G#5', 0.2],
                              ];
                    ulReed(s, t, phrase, 0.06);
                }
                if (bar === 3 && step === 0) H(['C#5', 'F5', 'G#5']).forEach((f, k) => ulBell(s, t + k * 0.03, f, 0.05, 1));
            },
        },
    },
};

// =========================================================================== monsoon_calm

const MC_LOBBY: (string | null)[][] = [
    ['E5', null, 'G4', null, 'C5', null, 'D5', null],
    ['E5', null, 'G4', null, 'A4', null, 'C5', null],
    ['D5', null, 'A4', null, 'G5', null, 'E5', null],
    ['C5', null, 'G4', null, 'D5', null, null, null],
];
const MC_LOW = ['C4', 'A3', 'F3', 'G3'];
const MC_ARP = [
    ['C3', 'G3', 'B3', 'D4', 'E4', 'B4', 'D5', 'E5'],
    ['A2', 'E3', 'G3', 'B3', 'C4', 'G4', 'B4', 'C5'],
];

function mcRainStart(level: number): (env: MusicEnv, t: number) => () => void {
    return (env, t) => {
        const bed = noiseBed(env, t, { pink: true, type: 'lowpass', freq: 1500, gain: level, lfos: [[0.07, level * 0.25]] });
        env.state.bed = bed.gain;
        env.state.bedLevel = level;
        return bed.stop;
    };
}

function mcReverb(s: Synth, node: AudioNode, amount: number): void {
    s.send(node, amount);
}

const monsoonCalm: ThemePack = {
    quietMusic: true,
    moments: {
        join: (s, t) => s.kalimba({ t, freq: pickNote(['C6', 'D6', 'E6', 'G6', 'A6']), gain: 0.07, dur: 1 }),
        countdown_tick: (s, t, o) => s.kalimba({ t, freq: hz(at(['E5', 'D5', 'C5'], Math.min(2, o.step), 'E5')), gain: 0.07, dur: 1 }),
        go: (s, t) => {
            s.kalimba({ t, freq: hz('C5'), gain: 0.08 });
            s.kalimba({ t, freq: hz('G5'), gain: 0.07 });
        },
        // Calm theme: no per-second tick, only the soft clock in the last 5 s.
        last5_tick: (s, t) => {
            s.tone({ t, freq: 700, dur: 0.02, gain: 0.1, attack: 0.001 });
            s.noise({ t, dur: 0.004, gain: 0.03, type: 'highpass', freq: 3000 });
        },
        lock_in: (s, t) => s.tone({ t, freq: 480, glideTo: 1100, glideTime: 0.05, dur: 0.12, gain: 0.09 }),
        all_answered: (s, t) => {
            H(['C5', 'E5', 'G5']).forEach((f, i) => s.kalimba({ t: t + i * 0.12, freq: f, gain: 0.07 }));
        },
        time_up: (s, t) => {
            const g = s.gainNode(1);
            mcReverb(s, g, 0.4);
            s.fm({ t, freq: 1320, ratio: 2.756, index: 1.2, dur: s.res.lite ? 1.6 : 2.5, gain: 0.09, dest: g });
        },
        reveal: (s, t) => {
            H(['C5', 'E5', 'A5']).forEach((f, i) => s.kalimba({ t: t + i * 0.04, freq: f, gain: 0.06 }));
        },
        correct: (s, t) => {
            s.kalimba({ t, freq: hz('C5'), gain: 0.12 });
            s.kalimba({ t: t + 0.14, freq: hz('G5'), gain: 0.12 });
        },
        wrong: (s, t) => s.kalimba({ t, freq: hz('A3'), gain: 0.09, muted: true, dur: 0.9 }),
        no_answer: (s, t) => s.kalimba({ t, freq: hz('G3'), gain: 0.07, muted: true, dur: 0.8 }),
        streak: (s, t, o) => {
            const n = Math.min(4, Math.max(2, Math.round(o.intensity)));
            H(['C5', 'D5', 'E5', 'G5']).slice(0, n).forEach((f, i) => s.kalimba({ t: t + i * 0.1, freq: f, gain: 0.07 }));
        },
        rank_up: (s, t) => {
            s.tone({ t, freq: 480, glideTo: 1100, glideTime: 0.05, dur: 0.12, gain: 0.07 });
            s.kalimba({ t: t + 0.1, freq: hz('E5'), gain: 0.07 });
        },
        scoreboard: (s, t) => {
            s.sweep({ t, dur: 1, from: 300, to: 900, gain: 0.03, peakAt: 0.5, pink: true });
            s.kalimba({ t: t + 0.4, freq: hz('C5'), gain: 0.06 });
        },
        podium_roll: (s, t) => {
            H(['C5', 'D5', 'E5', 'G5', 'A5', 'C6']).forEach((f, i) => s.kalimba({ t: t + i * 0.4, freq: f, gain: 0.05 + i * 0.006, dur: 1 }));
            s.sweep({ t, dur: 2.6, from: 300, to: 1200, gain: 0.03, peakAt: 0.9, pink: true });
        },
        podium_hit_3: (s, t) => {
            const g = s.gainNode(1);
            mcReverb(s, g, 0.35);
            s.kalimba({ t, freq: hz('C4'), gain: 0.1, dest: g });
            s.kalimba({ t: t + 0.08, freq: hz('G4'), gain: 0.09, dest: g });
        },
        podium_hit_2: (s, t) => {
            const g = s.gainNode(1);
            mcReverb(s, g, 0.35);
            H(['C4', 'G4', 'D5']).forEach((f, i) => s.kalimba({ t: t + i * 0.08, freq: f, gain: 0.09, dest: g }));
        },
        podium_hit_1: (s, t) => {
            const g = s.gainNode(1);
            mcReverb(s, g, 0.45);
            H(['C3', 'G3', 'B3', 'D4', 'E4', 'G4', 'B4', 'D5']).forEach((f, i) => s.kalimba({ t: t + i * 0.09, freq: f, gain: 0.09, dur: 1.8, dest: g }));
            s.fm({ t: t + 0.8, freq: 1568, ratio: 2.756, index: 1, dur: s.res.lite ? 1.4 : 2.4, gain: 0.06, dest: g });
        },
        theme_switch: (s, t) => s.fm({ t, freq: 1320, ratio: 2.756, index: 1, dur: 0.8, gain: 0.06 }),
    },
    music: {
        lobby: {
            bpm: 70,
            stepsPerBeat: 2,
            beatsPerBar: 4,
            bars: 4,
            gain: 0.9,
            start: mcRainStart(0.025),
            step: (s, i) => {
                const n = at(at(MC_LOBBY, i.bar, []), i.step, null);
                if (n) s.kalimba({ t: i.t, freq: hz(n), gain: 0.09 });
                if (i.step === 0) s.kalimba({ t: i.t, freq: hz(at(MC_LOW, i.bar, 'C4')), gain: 0.07, dur: 2 });
            },
        },
        question: {
            bpm: 70,
            stepsPerBeat: 2,
            beatsPerBar: 4,
            bars: 4,
            gain: 0.8,
            start: mcRainStart(0.02),
            step: (s, i) => {
                if (i.step !== 0 && i.step !== 4) return;
                const n = at(at(MC_LOBBY, i.bar, []), i.step, null);
                if (n) s.kalimba({ t: i.t, freq: hz(n), gain: 0.06 });
            },
        },
        podium: {
            bpm: 76,
            stepsPerBeat: 2,
            beatsPerBar: 4,
            bars: 2,
            gain: 0.9,
            start: mcRainStart(0.02),
            step: (s, i) => {
                const g = s.gainNode(1);
                mcReverb(s, g, 0.35);
                s.kalimba({ t: i.t, freq: hz(at(at(MC_ARP, i.bar, []), i.step, 'C4')), gain: 0.08, dur: 1.8, dest: g });
            },
        },
    },
};

// =========================================================================== clarity (earcons)

let clarityLast5At = -10;

function padChord(s: Synth, t: number, names: string[], dur: number, gain: number): void {
    for (const n of names) {
        const osc = s.ctx.createOscillator();
        osc.frequency.value = hz(n);
        const g = s.gainNode(0);
        g.gain.setValueAtTime(0, t);
        g.gain.linearRampToValueAtTime(gain, t + 1.2);
        g.gain.setValueAtTime(gain, t + dur - 1.5);
        g.gain.linearRampToValueAtTime(0, t + dur);
        osc.connect(g);
        osc.start(t);
        osc.stop(t + dur + 0.05);
    }
}

const CL_PAD = [
    ['C4', 'E4', 'G4', 'B4'],
    ['A3', 'C4', 'E4', 'G4'],
    ['F3', 'A3', 'C4', 'E4'],
    ['G3', 'B3', 'D4', 'E4'],
];

function clarityPad(gain: number): MusicDef {
    return {
        bpm: 60,
        stepsPerBeat: 1,
        beatsPerBar: 4,
        bars: 8,
        gain: 1,
        step: (s, i) => {
            if (i.step !== 0 || i.bar % 2 !== 0) return;
            padChord(s, i.t, at(CL_PAD, i.bar / 2, []), i.stepDur * 8 + 0.6, gain);
        },
    };
}

const clarity: ThemePack = {
    quietMusic: true,
    moments: {
        join: (s, t) => s.beep({ t, freq: 880, dur: 0.06, gain: 0.08 }),
        countdown_tick: (s, t) => s.beep({ t, freq: 600, dur: 0.08, gain: 0.18 }),
        go: (s, t) => s.beep({ t, freq: 900, dur: 0.15, gain: 0.2 }),
        // Time warning: 3 short beeps when the last 5 s start; quiet for the following seconds.
        last5_tick: (s, t) => {
            if (t - clarityLast5At < 1.6) {
                clarityLast5At = t;
                return;
            }
            clarityLast5At = t;
            [0, 0.14, 0.28].forEach((dt) => s.beep({ t: t + dt, freq: 1000, dur: 0.08, gain: 0.2 }));
        },
        lock_in: (s, t) => {
            s.beep({ t, freq: 520, dur: 0.05, gain: 0.15 });
            s.beep({ t: t + 0.06, freq: 660, dur: 0.05, gain: 0.15 });
        },
        all_answered: (s, t) => {
            s.beep({ t, freq: 660, dur: 0.1, gain: 0.18 });
            s.beep({ t: t + 0.12, freq: 990, dur: 0.12, gain: 0.18 });
        },
        time_up: (s, t) => {
            s.beep({ t, freq: 880, dur: 0.18, gain: 0.2 });
            s.beep({ t: t + 0.2, freq: 440, dur: 0.26, gain: 0.2 });
        },
        reveal: (s, t) => s.beep({ t, freq: 740, dur: 0.15, gain: 0.18 }),
        correct: (s, t) => {
            s.beep({ t, freq: 660, dur: 0.12, gain: 0.22 });
            s.beep({ t: t + 0.13, freq: 880, dur: 0.12, gain: 0.22 });
        },
        wrong: (s, t) => s.beep({ t, freq: 330, dur: 0.3, gain: 0.16 }),
        no_answer: (s, t) => {
            s.beep({ t, freq: 392, dur: 0.1, gain: 0.16 });
            s.beep({ t: t + 0.12, freq: 330, dur: 0.14, gain: 0.16 });
        },
        streak: (s, t) => [660, 880, 1100].forEach((f, i) => s.beep({ t: t + i * 0.07, freq: f, dur: 0.06, gain: 0.16 })),
        rank_up: (s, t) => {
            s.beep({ t, freq: 523, dur: 0.09, gain: 0.16 });
            s.beep({ t: t + 0.1, freq: 784, dur: 0.12, gain: 0.16 });
        },
        scoreboard: (s, t) => s.beep({ t, freq: 600, dur: 0.08, gain: 0.14 }),
        podium_roll: (s, t) => s.beep({ t, freq: 440, dur: 0.2, gain: 0.14 }),
        podium_hit_3: (s, t) => s.beep({ t, freq: 523, dur: 0.2, gain: 0.2 }),
        podium_hit_2: (s, t) => {
            s.beep({ t, freq: 523, dur: 0.14, gain: 0.2 });
            s.beep({ t: t + 0.16, freq: 659, dur: 0.2, gain: 0.2 });
        },
        podium_hit_1: (s, t) => [523, 659, 784, 1047].forEach((f, i) => s.beep({ t: t + i * 0.14, freq: f, dur: i === 3 ? 0.35 : 0.12, gain: 0.2 })),
        theme_switch: (s, t) => {
            s.beep({ t, freq: 880, dur: 0.05, gain: 0.1 });
            s.beep({ t: t + 0.08, freq: 880, dur: 0.05, gain: 0.1 });
        },
    },
    music: {
        lobby: clarityPad(0.03),
        question: clarityPad(0.02),
        podium: clarityPad(0.035),
    },
};

export const SOUND_PACKS: Record<GameThemeId, ThemePack> = {
    block_party: blockParty,
    arcade_pop: arcadePop,
    prime_time: primeTime,
    boundary_night: boundaryNight,
    utsav_lights: utsavLights,
    monsoon_calm: monsoonCalm,
    clarity,
};

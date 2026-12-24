/**
 * Web Audio synthesis primitives (no samples): tones, FM bells, filtered noise, drums,
 * Karplus-Strong plucks, kalimba, brass stabs, reed, horn, crowd. Every source is scheduled
 * with start/stop times and tracked so a voice can be faded and stopped early.
 *
 * SYNCED FILE (see ../themes.ts header).
 */

export interface SynthResources {
    ctx: BaseAudioContext;
    /** White noise, 2 s, loopable. */
    noise: AudioBuffer;
    /** Pink noise, 3 s, loopable. */
    pink: AudioBuffer;
    /** Reverb send input (ConvolverNode chain) or null on phones / low-power devices. */
    reverb: AudioNode | null;
    /** Phone-safe mode: fewer oscillators per note, shorter tails. */
    lite: boolean;
    pluckCache: Map<string, AudioBuffer>;
}

const NOTE_INDEX: Record<string, number> = { C: 0, D: 2, E: 4, F: 5, G: 7, A: 9, B: 11 };

/** 'A4' → 440, 'C#5', 'Bb3'. Unknown → 440. */
export function hz(name: string): number {
    const m = /^([A-G])(#|b)?(-?\d)$/.exec(name);
    if (!m) return 440;
    const base = NOTE_INDEX[m[1] ?? 'A'] ?? 9;
    const acc = m[2] === '#' ? 1 : m[2] === 'b' ? -1 : 0;
    const octave = Number(m[3]);
    const midi = (octave + 1) * 12 + base + acc;
    return 440 * Math.pow(2, (midi - 69) / 12);
}

export function semis(freq: number, n: number): number {
    return freq * Math.pow(2, n / 12);
}

const SILENT = 0.0001;

export class Synth {
    readonly ctx: BaseAudioContext;
    readonly out: AudioNode;
    readonly res: SynthResources;
    readonly sources: AudioScheduledSourceNode[] = [];
    readonly cleanups: (() => void)[] = [];
    /** Latest scheduled stop time (ctx seconds). */
    end = 0;

    constructor(res: SynthResources, out: AudioNode) {
        this.res = res;
        this.ctx = res.ctx;
        this.out = out;
    }

    private track(src: AudioScheduledSourceNode, start: number, stop: number): void {
        src.start(start);
        src.stop(stop);
        this.sources.push(src);
        if (stop > this.end) this.end = stop;
    }

    gainNode(value: number, dest: AudioNode = this.out): GainNode {
        const g = this.ctx.createGain();
        g.gain.value = value;
        g.connect(dest);
        return g;
    }

    filter(type: BiquadFilterType, freq: number, q = 0.7, dest: AudioNode = this.out): BiquadFilterNode {
        const f = this.ctx.createBiquadFilter();
        f.type = type;
        f.frequency.value = freq;
        f.Q.value = q;
        f.connect(dest);
        return f;
    }

    /** Send part of a node to the shared reverb (no-op without one). */
    send(node: AudioNode, amount: number): void {
        if (!this.res.reverb || amount <= 0) return;
        const g = this.ctx.createGain();
        g.gain.value = amount;
        node.connect(g);
        g.connect(this.res.reverb);
    }

    /** Feedback echo (shimmer tail). Disconnected automatically after the voice ends. */
    echo(time = 0.18, feedback = 0.35, wet = 0.3, dest: AudioNode = this.out): AudioNode {
        const input = this.ctx.createGain();
        const delay = this.ctx.createDelay(1);
        const fb = this.ctx.createGain();
        const wetGain = this.ctx.createGain();
        const tone = this.ctx.createBiquadFilter();
        delay.delayTime.value = time;
        fb.gain.value = feedback;
        wetGain.gain.value = wet;
        tone.type = 'lowpass';
        tone.frequency.value = 3800;
        input.connect(dest);
        input.connect(delay);
        delay.connect(tone);
        tone.connect(fb);
        fb.connect(delay);
        tone.connect(wetGain);
        wetGain.connect(dest);
        this.end = Math.max(this.end, this.ctx.currentTime + 1.6);
        this.cleanups.push(() => {
            input.disconnect();
            delay.disconnect();
            fb.disconnect();
            tone.disconnect();
            wetGain.disconnect();
        });
        return input;
    }

    /** Attack → peak → exponential decay to silence at t + dur. */
    private envelope(param: AudioParam, t: number, peak: number, attack: number, dur: number): void {
        const a = Math.max(0.001, attack);
        param.setValueAtTime(SILENT, t);
        param.linearRampToValueAtTime(Math.max(SILENT, peak), t + a);
        param.exponentialRampToValueAtTime(SILENT, t + Math.max(a + 0.005, dur));
    }

    tone(o: {
        t: number;
        freq: number;
        dur: number;
        type?: OscillatorType;
        gain?: number;
        attack?: number;
        glideTo?: number;
        glideTime?: number;
        detune?: number;
        dest?: AudioNode;
    }): void {
        const osc = this.ctx.createOscillator();
        osc.type = o.type ?? 'sine';
        osc.frequency.setValueAtTime(o.freq, o.t);
        if (o.glideTo) osc.frequency.exponentialRampToValueAtTime(o.glideTo, o.t + (o.glideTime ?? o.dur));
        if (o.detune) osc.detune.value = o.detune;
        const g = this.gainNode(0, o.dest ?? this.out);
        this.envelope(g.gain, o.t, o.gain ?? 0.2, o.attack ?? 0.004, o.dur);
        osc.connect(g);
        this.track(osc, o.t, o.t + o.dur + 0.03);
    }

    /** Flat beep with short linear edges (clarity earcons: no ambiguity in pitch). */
    beep(o: { t: number; freq: number; dur: number; gain?: number; type?: OscillatorType; dest?: AudioNode }): void {
        const osc = this.ctx.createOscillator();
        osc.type = o.type ?? 'sine';
        osc.frequency.value = o.freq;
        const g = this.gainNode(0, o.dest ?? this.out);
        const peak = o.gain ?? 0.22;
        g.gain.setValueAtTime(0, o.t);
        g.gain.linearRampToValueAtTime(peak, o.t + 0.006);
        g.gain.setValueAtTime(peak, o.t + Math.max(0.01, o.dur - 0.025));
        g.gain.linearRampToValueAtTime(0, o.t + o.dur);
        osc.connect(g);
        this.track(osc, o.t, o.t + o.dur + 0.02);
    }

    /** Two-operator FM bell / gong. */
    fm(o: {
        t: number;
        freq: number;
        ratio: number;
        index: number;
        dur: number;
        gain?: number;
        attack?: number;
        dest?: AudioNode;
    }): void {
        const car = this.ctx.createOscillator();
        const mod = this.ctx.createOscillator();
        const modGain = this.ctx.createGain();
        car.frequency.value = o.freq;
        mod.frequency.value = o.freq * o.ratio;
        const dev = Math.max(1, o.index * o.freq * o.ratio);
        modGain.gain.setValueAtTime(dev, o.t);
        modGain.gain.exponentialRampToValueAtTime(Math.max(0.5, dev * 0.04), o.t + o.dur * 0.75);
        mod.connect(modGain);
        modGain.connect(car.frequency);
        const g = this.gainNode(0, o.dest ?? this.out);
        this.envelope(g.gain, o.t, o.gain ?? 0.2, o.attack ?? 0.002, o.dur);
        car.connect(g);
        this.track(car, o.t, o.t + o.dur + 0.03);
        this.track(mod, o.t, o.t + o.dur + 0.03);
    }

    bell(o: { t: number; freq: number; dur?: number; gain?: number; ratio?: number; index?: number; dest?: AudioNode }): void {
        this.fm({
            t: o.t,
            freq: o.freq,
            ratio: o.ratio ?? 3.5,
            index: o.index ?? 2,
            dur: (o.dur ?? 1) * (this.res.lite ? 0.7 : 1),
            gain: o.gain ?? 0.18,
            dest: o.dest,
        });
    }

    /** Filtered noise burst with optional frequency sweep. */
    noise(o: {
        t: number;
        dur: number;
        gain?: number;
        type?: BiquadFilterType;
        freq?: number;
        freqTo?: number;
        q?: number;
        attack?: number;
        pink?: boolean;
        dest?: AudioNode;
    }): void {
        const src = this.ctx.createBufferSource();
        const buf = o.pink ? this.res.pink : this.res.noise;
        src.buffer = buf;
        src.loop = true;
        const f = this.ctx.createBiquadFilter();
        f.type = o.type ?? 'bandpass';
        f.frequency.setValueAtTime(o.freq ?? 1000, o.t);
        if (o.freqTo) f.frequency.exponentialRampToValueAtTime(o.freqTo, o.t + o.dur);
        f.Q.value = o.q ?? 0.8;
        const g = this.gainNode(0, o.dest ?? this.out);
        this.envelope(g.gain, o.t, o.gain ?? 0.2, o.attack ?? 0.002, o.dur);
        src.connect(f);
        f.connect(g);
        const offset = Math.random() * Math.max(0, buf.duration - o.dur - 0.05);
        src.start(o.t, offset);
        src.stop(o.t + o.dur + 0.03);
        this.sources.push(src);
        if (o.t + o.dur + 0.03 > this.end) this.end = o.t + o.dur + 0.03;
    }

    /** Swell: noise through a swept band-pass whose level rises then falls (whoosh / riser). */
    sweep(o: {
        t: number;
        dur: number;
        from: number;
        to: number;
        gain?: number;
        q?: number;
        peakAt?: number;
        pink?: boolean;
        dest?: AudioNode;
    }): void {
        const src = this.ctx.createBufferSource();
        src.buffer = o.pink ? this.res.pink : this.res.noise;
        src.loop = true;
        const f = this.ctx.createBiquadFilter();
        f.type = 'bandpass';
        f.Q.value = o.q ?? 1.2;
        f.frequency.setValueAtTime(o.from, o.t);
        f.frequency.exponentialRampToValueAtTime(o.to, o.t + o.dur);
        const g = this.gainNode(0, o.dest ?? this.out);
        const peakT = o.t + o.dur * Math.min(0.98, Math.max(0.05, o.peakAt ?? 0.45));
        g.gain.setValueAtTime(SILENT, o.t);
        g.gain.exponentialRampToValueAtTime(Math.max(SILENT, o.gain ?? 0.15), peakT);
        g.gain.exponentialRampToValueAtTime(SILENT, o.t + o.dur);
        src.connect(f);
        f.connect(g);
        this.track(src, o.t, o.t + o.dur + 0.03);
    }

    /** Pitched drum: sine with a fast pitch drop plus a short noise thump. */
    drum(o: { t: number; f0: number; f1: number; dur: number; gain?: number; click?: number; clickFreq?: number; dest?: AudioNode }): void {
        const peak = o.gain ?? 0.35;
        this.tone({ t: o.t, freq: o.f0, glideTo: o.f1, glideTime: o.dur * 0.6, dur: o.dur, gain: peak, attack: 0.002, dest: o.dest });
        const click = o.click ?? 0.3;
        if (click > 0) {
            this.noise({ t: o.t, dur: 0.03, gain: peak * click, type: 'lowpass', freq: o.clickFreq ?? 500, q: 0.7, dest: o.dest });
        }
    }

    snare(o: { t: number; gain?: number; dest?: AudioNode }): void {
        const g = o.gain ?? 0.2;
        this.noise({ t: o.t, dur: 0.14, gain: g, type: 'bandpass', freq: 1800, q: 0.8, dest: o.dest });
        this.tone({ t: o.t, freq: 190, glideTo: 150, dur: 0.08, gain: g * 0.5, type: 'triangle', dest: o.dest });
    }

    hat(o: { t: number; gain?: number; decay?: number; dest?: AudioNode }): void {
        this.noise({ t: o.t, dur: o.decay ?? 0.04, gain: o.gain ?? 0.05, type: 'highpass', freq: 7000, q: 0.5, dest: o.dest });
    }

    cymbal(o: { t: number; gain?: number; dur?: number; dest?: AudioNode }): void {
        const dur = (o.dur ?? 2.5) * (this.res.lite ? 0.5 : 1);
        this.noise({ t: o.t, dur, gain: o.gain ?? 0.08, type: 'highpass', freq: 5500, q: 0.4, attack: 0.003, dest: o.dest });
    }

    woodblock(o: { t: number; freq?: number; gain?: number; dest?: AudioNode }): void {
        const f = o.freq ?? 1100;
        const g = o.gain ?? 0.22;
        this.tone({ t: o.t, freq: f, dur: 0.06, gain: g, attack: 0.001, dest: o.dest });
        this.tone({ t: o.t, freq: f * 1.82, dur: 0.012, gain: g * 0.4, attack: 0.0005, dest: o.dest });
    }

    /** Sparse random crackle (sparklers, split-flap clatter). */
    crackle(o: { t: number; dur: number; count: number; gain?: number; freq?: number; dest?: AudioNode }): void {
        const n = Math.max(1, Math.round(o.count * (this.res.lite ? 0.5 : 1)));
        for (let i = 0; i < n; i++) {
            const at = o.t + Math.random() * o.dur;
            this.noise({
                t: at,
                dur: 0.004 + Math.random() * 0.008,
                gain: (o.gain ?? 0.1) * (0.4 + Math.random() * 0.6),
                type: 'highpass',
                freq: o.freq ?? 3000,
                q: 0.5,
                dest: o.dest,
            });
        }
    }

    /** Re-triggered hits accelerating from rate0 to rate1 (Hz) over dur, with a crescendo. */
    roll(o: {
        t: number;
        dur: number;
        rate0: number;
        rate1: number;
        gain?: number;
        hit: (t: number, gain: number) => void;
    }): void {
        const r1 = this.res.lite ? Math.min(o.rate1, 16) : o.rate1;
        let at = o.t;
        const ratio = r1 / o.rate0;
        while (at < o.t + o.dur) {
            const p = (at - o.t) / o.dur;
            const rate = o.rate0 * Math.pow(ratio, p);
            o.hit(at, (o.gain ?? 0.2) * (0.35 + 0.65 * p));
            at += 1 / rate;
        }
    }

    private pluckBuffer(freq: number, dur: number, bright: number): AudioBuffer {
        const key = `${freq.toFixed(2)}|${dur}|${bright}`;
        const cached = this.res.pluckCache.get(key);
        if (cached) return cached;
        const sr = this.ctx.sampleRate;
        const len = Math.max(1, Math.floor(sr * dur));
        const period = Math.max(2, Math.round(sr / freq));
        const buf = this.ctx.createBuffer(1, len, sr);
        const data = buf.getChannelData(0);
        const ring = new Float32Array(period);
        let prev = 0;
        for (let i = 0; i < period; i++) {
            prev += bright * (Math.random() * 2 - 1 - prev);
            ring[i] = prev;
        }
        const loss = 0.996;
        let idx = 0;
        for (let i = 0; i < len; i++) {
            const cur = ring[idx] ?? 0;
            const nxt = ring[(idx + 1) % period] ?? 0;
            data[i] = cur;
            ring[idx] = (cur + nxt) * 0.5 * loss;
            idx = (idx + 1) % period;
        }
        const fade = Math.min(len, Math.floor(sr * 0.02));
        for (let i = 0; i < fade; i++) data[len - 1 - i] = (data[len - 1 - i] ?? 0) * (i / fade);
        if (this.res.pluckCache.size > 48) {
            const first = this.res.pluckCache.keys().next().value;
            if (first !== undefined) this.res.pluckCache.delete(first);
        }
        this.res.pluckCache.set(key, buf);
        return buf;
    }

    /** Karplus-Strong plucked string. */
    pluck(o: { t: number; freq: number; dur?: number; gain?: number; bright?: number; dest?: AudioNode }): void {
        const dur = (o.dur ?? 1.4) * (this.res.lite ? 0.7 : 1);
        const src = this.ctx.createBufferSource();
        src.buffer = this.pluckBuffer(o.freq, Math.round(dur * 10) / 10, o.bright ?? 0.6);
        const g = this.gainNode(o.gain ?? 0.25, o.dest ?? this.out);
        src.connect(g);
        this.track(src, o.t, o.t + dur + 0.02);
    }

    /** Kalimba tine: fundamental plus inharmonic partials (×2.76, ×5.4). */
    kalimba(o: { t: number; freq: number; gain?: number; dur?: number; muted?: boolean; dest?: AudioNode }): void {
        const dur = (o.dur ?? 1.5) * (this.res.lite ? 0.75 : 1);
        const g = o.gain ?? 0.12;
        const dest = o.muted ? this.filter('lowpass', 700, 0.5, o.dest ?? this.out) : (o.dest ?? this.out);
        this.tone({ t: o.t, freq: o.freq, dur, gain: g, attack: 0.003, dest });
        this.tone({ t: o.t, freq: o.freq * 2.76, dur: dur * 0.3, gain: g * 0.3, attack: 0.002, dest });
        if (!o.muted) this.tone({ t: o.t, freq: o.freq * 5.4, dur: dur * 0.12, gain: g * 0.12, attack: 0.001, dest });
    }

    /** Walking bass: sine + a little saw through a 400 Hz low-pass. */
    bass(o: { t: number; freq: number; dur: number; gain?: number; dest?: AudioNode }): void {
        const g = o.gain ?? 0.3;
        this.tone({ t: o.t, freq: o.freq, dur: o.dur, gain: g, attack: 0.006, dest: o.dest });
        const lp = this.filter('lowpass', 400, 0.8, o.dest ?? this.out);
        this.tone({ t: o.t, freq: o.freq, dur: o.dur * 0.8, gain: g * 0.28, type: 'sawtooth', attack: 0.006, dest: lp });
    }

    /** Brass stab: detuned saws per note through a snapping low-pass (300 → 2.5k → 800 Hz). */
    brass(o: { t: number; freqs: number[]; dur: number; gain?: number; dest?: AudioNode; bright?: number }): void {
        const voices = this.res.lite ? 1 : 3;
        const lp = this.ctx.createBiquadFilter();
        lp.type = 'lowpass';
        lp.Q.value = 1.1;
        const top = 2500 * (o.bright ?? 1);
        lp.frequency.setValueAtTime(300, o.t);
        lp.frequency.exponentialRampToValueAtTime(top, o.t + 0.04);
        lp.frequency.exponentialRampToValueAtTime(800, o.t + 0.12);
        lp.frequency.exponentialRampToValueAtTime(500, o.t + Math.max(0.15, o.dur));
        const g = this.gainNode(0, o.dest ?? this.out);
        const peak = (o.gain ?? 0.2) / Math.sqrt(Math.max(1, o.freqs.length * voices));
        g.gain.setValueAtTime(SILENT, o.t);
        g.gain.linearRampToValueAtTime(peak, o.t + 0.012);
        g.gain.setValueAtTime(peak, o.t + o.dur * 0.55);
        g.gain.exponentialRampToValueAtTime(SILENT, o.t + o.dur);
        lp.connect(g);
        for (const f of o.freqs) {
            for (let v = 0; v < voices; v++) {
                const osc = this.ctx.createOscillator();
                osc.type = 'sawtooth';
                osc.frequency.value = f;
                osc.detune.value = (v - (voices - 1) / 2) * 9;
                osc.connect(lp);
                this.track(osc, o.t, o.t + o.dur + 0.03);
            }
        }
    }

    /** Reed lead: saw with 5.5 Hz vibrato through a 1.2 kHz formant. */
    reed(o: { t: number; freq: number; dur: number; gain?: number; dest?: AudioNode }): void {
        const osc = this.ctx.createOscillator();
        osc.type = 'sawtooth';
        osc.frequency.value = o.freq;
        const lfo = this.ctx.createOscillator();
        const lfoGain = this.ctx.createGain();
        lfo.frequency.value = 5.5;
        lfoGain.gain.setValueAtTime(0, o.t);
        lfoGain.gain.linearRampToValueAtTime(o.freq * 0.007, o.t + Math.min(0.25, o.dur * 0.5));
        lfo.connect(lfoGain);
        lfoGain.connect(osc.frequency);
        const bp = this.filter('lowpass', 3200, 0.5, o.dest ?? this.out);
        const formant = this.ctx.createBiquadFilter();
        formant.type = 'peaking';
        formant.frequency.value = 1200;
        formant.Q.value = 1.4;
        formant.gain.value = 9;
        formant.connect(bp);
        const g = this.ctx.createGain();
        const peak = o.gain ?? 0.12;
        g.gain.setValueAtTime(SILENT, o.t);
        g.gain.linearRampToValueAtTime(peak, o.t + 0.04);
        g.gain.setValueAtTime(peak, o.t + Math.max(0.05, o.dur - 0.08));
        g.gain.exponentialRampToValueAtTime(SILENT, o.t + o.dur + 0.06);
        g.connect(formant);
        osc.connect(g);
        this.track(osc, o.t, o.t + o.dur + 0.1);
        this.track(lfo, o.t, o.t + o.dur + 0.1);
    }

    /** Stadium horn: saw + square with a little pitch scoop, low-passed. */
    horn(o: { t: number; freq: number; dur: number; gain?: number; dest?: AudioNode }): void {
        const lp = this.filter('lowpass', 1500, 0.7, o.dest ?? this.out);
        const g = this.ctx.createGain();
        const peak = o.gain ?? 0.12;
        g.gain.setValueAtTime(SILENT, o.t);
        g.gain.linearRampToValueAtTime(peak, o.t + 0.03);
        g.gain.setValueAtTime(peak, o.t + Math.max(0.04, o.dur - 0.1));
        g.gain.exponentialRampToValueAtTime(SILENT, o.t + o.dur + 0.12);
        g.connect(lp);
        const types: OscillatorType[] = this.res.lite ? ['sawtooth'] : ['sawtooth', 'square'];
        for (const type of types) {
            const osc = this.ctx.createOscillator();
            osc.type = type;
            osc.frequency.setValueAtTime(o.freq * 0.94, o.t);
            osc.frequency.exponentialRampToValueAtTime(o.freq, o.t + 0.06);
            const og = this.ctx.createGain();
            og.gain.value = type === 'square' ? 0.45 : 1;
            osc.connect(og);
            og.connect(g);
            this.track(osc, o.t, o.t + o.dur + 0.15);
        }
    }

    /** Crowd cheer: pink noise through a band-pass sweeping up, plus body. */
    cheer(o: { t: number; dur?: number; gain?: number; dest?: AudioNode }): void {
        const dur = o.dur ?? 0.8;
        const g = o.gain ?? 0.14;
        this.sweep({ t: o.t, dur, from: 500, to: 3000, gain: g, q: 0.7, peakAt: 0.25, pink: true, dest: o.dest });
        this.noise({ t: o.t, dur: dur * 1.1, gain: g * 0.6, type: 'lowpass', freq: 1100, attack: 0.08, pink: true, dest: o.dest });
    }

    /** Crowd "ooh": two detuned saws through vowel formants, gliding down. */
    ooh(o: { t: number; dur?: number; gain?: number; dest?: AudioNode }): void {
        const dur = o.dur ?? 0.7;
        const g = this.gainNode(0, o.dest ?? this.out);
        g.gain.setValueAtTime(SILENT, o.t);
        g.gain.linearRampToValueAtTime(o.gain ?? 0.1, o.t + 0.08);
        g.gain.exponentialRampToValueAtTime(SILENT, o.t + dur);
        const f1 = this.filter('bandpass', 500, 4, g);
        const f2 = this.filter('bandpass', 900, 4, g);
        for (const [f, det] of [
            [240, -12],
            [244, 10],
        ] as const) {
            const osc = this.ctx.createOscillator();
            osc.type = 'sawtooth';
            osc.frequency.setValueAtTime(f, o.t);
            osc.frequency.exponentialRampToValueAtTime(f * 0.8, o.t + dur);
            osc.detune.value = det;
            osc.connect(f1);
            osc.connect(f2);
            this.track(osc, o.t, o.t + dur + 0.03);
        }
    }

    /** Bat-on-ball "thock". */
    thock(o: { t: number; gain?: number; dest?: AudioNode }): void {
        const g = o.gain ?? 0.3;
        this.noise({ t: o.t, dur: 0.012, gain: g, type: 'bandpass', freq: 2400, q: 1.5, dest: o.dest });
        this.tone({ t: o.t, freq: 900, glideTo: 600, glideTime: 0.04, dur: 0.06, gain: g * 0.8, attack: 0.001, dest: o.dest });
    }

    /** Stump tap (tick): short high sine plus a tiny click. */
    tap(o: { t: number; freq?: number; gain?: number; dest?: AudioNode }): void {
        const g = o.gain ?? 0.2;
        this.tone({ t: o.t, freq: o.freq ?? 1600, dur: 0.035, gain: g, attack: 0.0008, dest: o.dest });
        this.noise({ t: o.t, dur: 0.006, gain: g * 0.4, type: 'highpass', freq: 3000, dest: o.dest });
    }

    /** Sparkle: quick shimmer of high sine pings. */
    sparkle(o: { t: number; gain?: number; count?: number; base?: number; dest?: AudioNode }): void {
        const n = o.count ?? 5;
        const base = o.base ?? 2093;
        const steps = [0, 4, 7, 12, 16, 19, 24];
        for (let i = 0; i < n; i++) {
            this.tone({
                t: o.t + i * 0.035,
                freq: semis(base, steps[i % steps.length] ?? 0),
                dur: 0.16,
                gain: (o.gain ?? 0.05) * (1 - i / (n + 1)),
                attack: 0.001,
                dest: o.dest,
            });
        }
    }
}

// ---- shared buffers --------------------------------------------------------------------------

export function makeNoiseBuffer(ctx: BaseAudioContext, seconds: number): AudioBuffer {
    const len = Math.floor(ctx.sampleRate * seconds);
    const buf = ctx.createBuffer(1, len, ctx.sampleRate);
    const d = buf.getChannelData(0);
    for (let i = 0; i < len; i++) d[i] = Math.random() * 2 - 1;
    return buf;
}

/** Pink noise (Paul Kellet's filter). */
export function makePinkBuffer(ctx: BaseAudioContext, seconds: number): AudioBuffer {
    const len = Math.floor(ctx.sampleRate * seconds);
    const buf = ctx.createBuffer(1, len, ctx.sampleRate);
    const d = buf.getChannelData(0);
    let b0 = 0;
    let b1 = 0;
    let b2 = 0;
    let b3 = 0;
    let b4 = 0;
    let b5 = 0;
    let b6 = 0;
    for (let i = 0; i < len; i++) {
        const w = Math.random() * 2 - 1;
        b0 = 0.99886 * b0 + w * 0.0555179;
        b1 = 0.99332 * b1 + w * 0.0750759;
        b2 = 0.969 * b2 + w * 0.153852;
        b3 = 0.8665 * b3 + w * 0.3104856;
        b4 = 0.55 * b4 + w * 0.5329522;
        b5 = -0.7616 * b5 - w * 0.016898;
        d[i] = (b0 + b1 + b2 + b3 + b4 + b5 + b6 + w * 0.5362) * 0.11;
        b6 = w * 0.115926;
    }
    return buf;
}

/** Generated stereo impulse response: decaying noise (no samples shipped). */
export function makeImpulse(ctx: BaseAudioContext, seconds: number, decay: number): AudioBuffer {
    const len = Math.floor(ctx.sampleRate * seconds);
    const buf = ctx.createBuffer(2, len, ctx.sampleRate);
    for (let c = 0; c < 2; c++) {
        const d = buf.getChannelData(c);
        for (let i = 0; i < len; i++) d[i] = (Math.random() * 2 - 1) * Math.pow(1 - i / len, decay);
    }
    return buf;
}

/**
 * The ringtone for an incoming WhatsApp call, made with the Web Audio API so there is no sound
 * file to ship. A two-burst phone ring that repeats until stopped.
 *
 * Browsers keep audio muted until the person has touched the page. primeCallSound() waits for the
 * first click / key press and unlocks the audio then, so a call that rings later can be heard.
 * If the browser still refuses, ringing is silently skipped: the popup carries the call anyway.
 */

const RING_EVERY_MS = 3000;
const BURST_SECONDS = 0.4;
const GAP_SECONDS = 0.2;
const VOLUME = 0.15;

let ctx: AudioContext | null = null;
let timer: ReturnType<typeof setInterval> | null = null;
let primed = false;

function audioContext(): AudioContext | null {
    if (typeof window === 'undefined') return null;
    if (!ctx) {
        const Ctor =
            window.AudioContext ??
            (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
        if (!Ctor) return null;
        try {
            ctx = new Ctor();
        } catch {
            return null;
        }
    }
    return ctx;
}

/** Unlock audio on the first touch of the page. Safe to call more than once. */
export function primeCallSound() {
    if (primed || typeof document === 'undefined') return;
    primed = true;
    const unlock = () => {
        void audioContext()?.resume();
        document.removeEventListener('pointerdown', unlock);
        document.removeEventListener('keydown', unlock);
    };
    document.addEventListener('pointerdown', unlock);
    document.addEventListener('keydown', unlock);
}

function burst(c: AudioContext, at: number) {
    const gain = c.createGain();
    gain.gain.setValueAtTime(0, at);
    gain.gain.linearRampToValueAtTime(VOLUME, at + 0.03);
    gain.gain.setValueAtTime(VOLUME, at + BURST_SECONDS - 0.05);
    gain.gain.linearRampToValueAtTime(0, at + BURST_SECONDS);
    gain.connect(c.destination);
    // The two frequencies of a classic ring.
    for (const hz of [440, 480]) {
        const osc = c.createOscillator();
        osc.type = 'sine';
        osc.frequency.value = hz;
        osc.connect(gain);
        osc.start(at);
        osc.stop(at + BURST_SECONDS);
    }
}

function ringOnce() {
    const c = audioContext();
    if (!c) return;
    if (c.state === 'suspended') {
        c.resume().catch(() => undefined);
        // Still locked: skip this ring rather than queue sound that plays all at once later.
        if (c.state === 'suspended') return;
    }
    const now = c.currentTime;
    burst(c, now);
    burst(c, now + BURST_SECONDS + GAP_SECONDS);
}

export function startRinging() {
    if (timer) return;
    ringOnce();
    timer = setInterval(ringOnce, RING_EVERY_MS);
}

export function stopRinging() {
    if (timer) clearInterval(timer);
    timer = null;
}

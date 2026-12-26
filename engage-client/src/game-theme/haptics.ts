/**
 * Short, gentle vibration patterns for phones (Android; iOS Safari has no Vibration API,
 * so this is a silent no-op there). Safe to call anywhere, any time.
 *
 * SYNCED FILE (see themes.ts header).
 */

export type HapticKind = 'tap' | 'lock' | 'tick' | 'correct' | 'wrong';

const PATTERNS: Record<HapticKind, number | number[]> = {
    tap: 10,
    tick: 8,
    lock: [14, 40, 22],
    correct: [24, 50, 24, 50, 60],
    wrong: [70, 60, 70],
};

let lastAt = 0;

export function haptic(kind: HapticKind): void {
    if (typeof navigator === 'undefined' || typeof navigator.vibrate !== 'function') return;
    const now = Date.now();
    // Ticks can arrive every second next to other cues: never stack vibrations.
    if (kind === 'tick' && now - lastAt < 250) return;
    lastAt = now;
    try {
        navigator.vibrate(PATTERNS[kind] ?? 10);
    } catch {
        /* blocked by the browser (no user activation yet) */
    }
}

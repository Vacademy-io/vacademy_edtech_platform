import { describe, expect, it } from 'vitest';
import { arrangeStrips } from '../strip-layout';
import type { ArrangedStrip, StripToArrange } from '../strip-layout';

const viewport = { width: 1200, height: 800 };
const insets = { top: 8, right: 8, bottom: 84, left: 8 };
const FULL = { width: 420, height: 52 };
const CHIP = { width: 140, height: 44 };

const strip = (id: string, left: number, focused = false, width = 300): StripToArrange => ({
    id,
    embed: { left, top: 100, width, height: 200 },
    full: FULL,
    compact: CHIP,
    focused,
});

const arrange = (strips: StripToArrange[]) => arrangeStrips({ strips, viewport, insets, gap: 8 });

function rect(placed: ArrangedStrip) {
    const size = placed.compact ? CHIP : FULL;
    return {
        left: placed.x,
        top: placed.y,
        right: placed.x + size.width,
        bottom: placed.y + size.height,
    };
}
function touch(a: ArrangedStrip | undefined, b: ArrangedStrip | undefined): boolean {
    if (!a || !b) throw new Error('strip not placed');
    const p = rect(a);
    const q = rect(b);
    return p.left < q.right && p.right > q.left && p.top < q.bottom && p.bottom > q.top;
}

describe('control strips of items side by side', () => {
    it('leaves every strip in full while they do not meet', () => {
        const out = arrange([strip('a', 20, false, 500), strip('b', 620, false, 500)]);
        expect(out.a?.compact).toBe(false);
        expect(out.b?.compact).toBe(false);
        expect(touch(out.a, out.b)).toBe(false);
    });

    it('shrinks the later strip to a chip where two would meet, clear of the full one', () => {
        const out = arrange([strip('a', 100), strip('b', 420)]);
        expect(out.a?.compact).toBe(false);
        expect(out.b?.compact).toBe(true);
        expect(out.b?.visible).toBe(true);
        expect(touch(out.a, out.b)).toBe(false);
    });

    it('always shows the focused item in full, whatever its place in the list', () => {
        const out = arrange([strip('a', 100), strip('b', 420, true)]);
        expect(out.b?.compact).toBe(false);
        expect(out.a?.compact).toBe(true);
        expect(touch(out.a, out.b)).toBe(false);
    });

    it('never leaves two full strips on each other, however many items there are', () => {
        const strips = [0, 1, 2, 3, 4, 5].map((i) => strip(`s${i}`, 40 + i * 190, i === 3, 180));
        const out = arrange(strips);
        const full = strips.map((s) => out[s.id]).filter((placed) => placed && !placed.compact);
        expect(full.length).toBeGreaterThan(0);
        full.forEach((a, i) =>
            full.forEach((b, j) => {
                if (i < j) expect(touch(a, b)).toBe(false);
            })
        );
        expect(out.s3?.compact).toBe(false);
    });

    it('moves a chip below the strip it would sit on', () => {
        // Two items almost on the same spot: the chip cannot be beside the full strip.
        const out = arrange([strip('a', 100), strip('b', 110)]);
        expect(out.b?.compact).toBe(true);
        expect(touch(out.a, out.b)).toBe(false);
        expect((out.b?.y ?? 0) > (out.a?.y ?? 0)).toBe(true);
    });

    it('hides the strip of an item that is out of view and gives it no room', () => {
        const out = arrange([strip('gone', -900), strip('b', 100)]);
        expect(out.gone?.visible).toBe(false);
        expect(out.b?.compact).toBe(false);
    });
});

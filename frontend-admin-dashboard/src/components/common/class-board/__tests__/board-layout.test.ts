import { describe, expect, it } from 'vitest';
import { DEFAULT_ASPECT, placeEmbed, safeAspect } from '../board-placement';
import { embedViewRect, placeStrip } from '../strip-layout';

describe('placement sizing', () => {
    const viewport = { width: 1600, height: 900 };

    it('centres a 16:9 item in what is on screen', () => {
        const rect = placeEmbed({ viewport, scrollX: 0, scrollY: 0, zoom: 1, aspect: 16 / 9 });
        expect(rect.width).toBe(880);
        expect(rect.height).toBe(495);
        expect(Math.abs(rect.x + rect.width / 2 - 800)).toBeLessThanOrEqual(1);
        expect(Math.abs(rect.y + rect.height / 2 - 450)).toBeLessThanOrEqual(1);
    });

    it('follows pan and zoom: same size on screen, centred in the viewport', () => {
        const rect = placeEmbed({
            viewport,
            scrollX: -1000,
            scrollY: 500,
            zoom: 2,
            aspect: 16 / 9,
        });
        expect(rect.width).toBe(440);
        // Scene centre = viewport centre / zoom − scroll.
        expect(Math.abs(rect.x + rect.width / 2 - (800 / 2 + 1000))).toBeLessThanOrEqual(1);
        expect(Math.abs(rect.y + rect.height / 2 - (450 / 2 - 500))).toBeLessThanOrEqual(1);
    });

    it('keeps a portrait page inside the screen height and its own proportions', () => {
        const aspect = 210 / 297;
        const rect = placeEmbed({ viewport, scrollX: 0, scrollY: 0, zoom: 1, aspect });
        expect(rect.height).toBeLessThanOrEqual(900 * 0.7 + 1);
        expect(rect.width / rect.height).toBeCloseTo(aspect, 2);
    });

    it('is never tiny on a phone nor huge on a wall display', () => {
        const small = placeEmbed({
            viewport: { width: 360, height: 640 },
            scrollX: 0,
            scrollY: 0,
            zoom: 1,
            aspect: 16 / 9,
        });
        expect(small.width).toBe(240);
        const big = placeEmbed({
            viewport: { width: 3840, height: 2160 },
            scrollX: 0,
            scrollY: 0,
            zoom: 1,
            aspect: 16 / 9,
        });
        expect(big.width).toBe(1280);
    });

    it('goes to the right of a lecture that is in the way, never on top of it', () => {
        const first = placeEmbed({ viewport, scrollX: 0, scrollY: 0, zoom: 1, aspect: 16 / 9 });
        const second = placeEmbed({
            viewport,
            scrollX: 0,
            scrollY: 0,
            zoom: 1,
            aspect: 16 / 9,
            occupied: [first],
        });
        expect(second.x).toBe(first.x + first.width + 48);
        expect(second.y).toBe(first.y);
        const third = placeEmbed({
            viewport,
            scrollX: 0,
            scrollY: 0,
            zoom: 1,
            aspect: 210 / 297,
            occupied: [first, second],
        });
        expect(third.x).toBe(second.x + second.width + 48);
        // The gap is the same on screen at any zoom.
        const zoomed = placeEmbed({
            viewport,
            scrollX: 0,
            scrollY: 0,
            zoom: 2,
            aspect: 16 / 9,
            occupied: [{ x: 300, y: 100, width: 200, height: 200 }],
        });
        expect(zoomed.x).toBe(300 + 200 + 24);
    });

    it('gets past a row of lectures at a zoom where the gap is not a whole number', () => {
        // A row as it was on a real board, seen at 90%: the gap is 53.33 units.
        const occupied = [
            { x: 1496, y: 172, width: 704, height: 396 },
            { x: 2248, y: 111, width: 690, height: 518 },
            { x: 2986, y: 111, width: 690, height: 518 },
        ];
        const rect = placeEmbed({
            viewport: { width: 1280, height: 739 },
            scrollX: -1881.9,
            scrollY: 40.6,
            zoom: 0.9,
            aspect: 16 / 9,
            occupied,
        });
        occupied.forEach((other) => {
            const apart =
                rect.x >= other.x + other.width ||
                rect.x + rect.width <= other.x ||
                rect.y >= other.y + other.height ||
                rect.y + rect.height <= other.y;
            expect(apart).toBe(true);
        });
        expect(rect.x).toBeGreaterThanOrEqual(2986 + 690 + 48 / 0.9);
    });

    it('stays in the centre when the other lectures are elsewhere', () => {
        const first = placeEmbed({ viewport, scrollX: 0, scrollY: 0, zoom: 1, aspect: 16 / 9 });
        const far = placeEmbed({
            viewport,
            scrollX: 0,
            scrollY: 0,
            zoom: 1,
            aspect: 16 / 9,
            occupied: [{ x: first.x, y: first.y + 2000, width: 800, height: 450 }],
        });
        expect(far).toEqual(first);
    });

    it('falls back to 16:9 for an unusable aspect or zoom', () => {
        expect(safeAspect(0)).toBe(DEFAULT_ASPECT);
        expect(safeAspect(NaN)).toBe(DEFAULT_ASPECT);
        expect(safeAspect(null)).toBe(DEFAULT_ASPECT);
        expect(safeAspect(4 / 3)).toBeCloseTo(4 / 3);
        const rect = placeEmbed({ viewport, scrollX: 0, scrollY: 0, zoom: 0, aspect: NaN });
        expect(rect.width / rect.height).toBeCloseTo(16 / 9, 2);
    });
});

describe('strip positioning', () => {
    const viewport = { width: 1000, height: 700 };
    const insets = { top: 8, right: 8, bottom: 84, left: 8 };
    const strip = { width: 300, height: 52 };

    it('maps an embed from scene to screen', () => {
        expect(
            embedViewRect(
                { x: 100, y: 50, width: 400, height: 225 },
                { scrollX: 20, scrollY: -10, zoom: 2 }
            )
        ).toEqual({ left: 240, top: 80, width: 800, height: 450 });
    });

    it('uses the box around a rotated embed', () => {
        const rect = embedViewRect(
            { x: 0, y: 0, width: 400, height: 200, angle: Math.PI / 2 },
            { scrollX: 0, scrollY: 0, zoom: 1 }
        );
        expect(rect.width).toBeCloseTo(200);
        expect(rect.height).toBeCloseTo(400);
        expect(rect.left).toBeCloseTo(100);
        expect(rect.top).toBeCloseTo(-100);
    });

    it('sits centred just under the embed', () => {
        const placed = placeStrip({
            embed: { left: 200, top: 100, width: 400, height: 225 },
            strip,
            viewport,
            insets,
            gap: 8,
        });
        expect(placed).toEqual({ x: 250, y: 333, visible: true, clamped: false });
    });

    it('stays on screen when the embed runs off the bottom or a side', () => {
        const low = placeStrip({
            embed: { left: 200, top: 400, width: 400, height: 600 },
            strip,
            viewport,
            insets,
            gap: 8,
        });
        expect(low.visible).toBe(true);
        expect(low.clamped).toBe(true);
        expect(low.y).toBe(700 - 84 - 52);

        const left = placeStrip({
            embed: { left: -350, top: 100, width: 400, height: 225 },
            strip,
            viewport,
            insets,
            gap: 8,
        });
        expect(left.x).toBe(8);
        expect(left.visible).toBe(true);

        const right = placeStrip({
            embed: { left: 950, top: 100, width: 400, height: 225 },
            strip,
            viewport,
            insets,
            gap: 8,
        });
        expect(right.x).toBe(1000 - 8 - 300);
    });

    it('is wider than a small embed without leaving the screen', () => {
        const placed = placeStrip({
            embed: { left: 500, top: 300, width: 40, height: 22 },
            strip,
            viewport,
            insets,
            gap: 8,
        });
        expect(placed).toMatchObject({ x: 370, y: 330, visible: true, clamped: false });
    });

    it('hides only when the embed is entirely out of view', () => {
        const base = { strip, viewport, insets, gap: 8 };
        expect(
            placeStrip({ ...base, embed: { left: 1001, top: 0, width: 100, height: 100 } }).visible
        ).toBe(false);
        expect(
            placeStrip({ ...base, embed: { left: -101, top: 0, width: 100, height: 100 } }).visible
        ).toBe(false);
        expect(
            placeStrip({ ...base, embed: { left: 0, top: -101, width: 100, height: 100 } }).visible
        ).toBe(false);
        expect(
            placeStrip({ ...base, embed: { left: 0, top: 701, width: 100, height: 100 } }).visible
        ).toBe(false);
        expect(
            placeStrip({ ...base, embed: { left: 999, top: 699, width: 100, height: 100 } }).visible
        ).toBe(true);
    });

    it('does not break on a viewport narrower than the strip', () => {
        const placed = placeStrip({
            embed: { left: 0, top: 0, width: 100, height: 100 },
            strip,
            viewport: { width: 200, height: 100 },
            insets,
            gap: 8,
        });
        expect(placed.x).toBe(8);
        expect(placed.y).toBe(8);
    });
});

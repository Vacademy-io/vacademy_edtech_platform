import { describe, expect, it, vi } from 'vitest';
import { render } from '@testing-library/react';

import strings from '../../../../../../../../../../../../public/locales/en/slideActivity.json';

const resolve = (key: string, options?: Record<string, unknown>): string => {
    const value = key
        .split('.')
        .reduce<unknown>(
            (acc, part) => (acc as Record<string, unknown> | undefined)?.[part],
            strings
        );
    if (typeof value !== 'string') throw new Error(`Missing translation: ${key}`);
    return value.replace(/\{\{(\w+)\}\}/g, (_, name: string) => String(options?.[name] ?? ''));
};
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: resolve }) }));

import {
    SimPathSketch,
    simFactText,
    simPath,
    simPathLayout,
    simPathStrokes,
} from '../simulation-record-panel';

describe('simPath', () => {
    it('reads "x,z,height;…" from the state of a live-control step', () => {
        expect(simPath({ battery_pct: 61, path_xzh: '0,0,2;4.5,-3,5.2;10,-3,5' })).toEqual([
            { x: 0, z: 0, h: 2 },
            { x: 4.5, z: -3, h: 5.2 },
            { x: 10, z: -3, h: 5 },
        ]);
    });

    it('is null for anything that is not a whole path', () => {
        expect(simPath(null)).toBeNull();
        expect(simPath('0,0,2;1,1,2')).toBeNull();
        expect(simPath([{ path_xzh: '0,0,2;1,1,2' }])).toBeNull();
        expect(simPath({ height_m: 12 })).toBeNull();
        expect(simPath({ path_xzh: 12 })).toBeNull();
        // one point is not a path
        expect(simPath({ path_xzh: '0,0,2' })).toBeNull();
        // a missing number, a word, an empty piece, a fourth number
        expect(simPath({ path_xzh: '0,0,2;1,1' })).toBeNull();
        expect(simPath({ path_xzh: '0,0,2;1,north,2' })).toBeNull();
        expect(simPath({ path_xzh: '0,0,2;;1,1,2' })).toBeNull();
        expect(simPath({ path_xzh: '0,0,2;1,,2' })).toBeNull();
        expect(simPath({ path_xzh: '0,0,2,9;1,1,2,9' })).toBeNull();
        expect(simPath({ path_xzh: '0,0,2;1e3,1,2' })).toBeNull();
        expect(simPath({ path_xzh: `0,0,2;${'1,1,2;'.repeat(400)}1,1,2` })).toBeNull();
        // strict: no space, no plus sign, no ';' at the end
        expect(simPath({ path_xzh: '0,0,2; 1,1,2' })).toBeNull();
        expect(simPath({ path_xzh: '0,0,2;+1,1,2' })).toBeNull();
        expect(simPath({ path_xzh: '0,0,2;1,1,2;' })).toBeNull();
    });

    it('takes 200 points and not 201, whatever their length', () => {
        const points = (n: number) => Array.from({ length: n }, (_, i) => `${i},0,2`).join(';');
        expect(points(201).length).toBeLessThan(2000);
        expect(simPath({ path_xzh: points(200) })).toHaveLength(200);
        expect(simPath({ path_xzh: points(201) })).toBeNull();
    });

    it('refuses numbers too long to draw', () => {
        // 320 digits is a finite-looking number that turns the drawing into NaN
        expect(simPath({ path_xzh: `1${'0'.repeat(320)},0,2;0,0,2` })).toBeNull();
        expect(simPath({ path_xzh: `0,0,${'9'.repeat(308)};0,0,2` })).toBeNull();
        expect(simPath({ path_xzh: '1234567,0,2;0,0,2' })).toBeNull();
        expect(simPath({ path_xzh: '0,0,2.0001;0,0,2' })).toBeNull();
        // the widest numbers that are taken still give a drawing made of real numbers
        const widest = simPath({
            path_xzh: '-999999.999,999999.999,-999999.999;999999.999,-999999.999,999999.999',
        });
        if (!widest) throw new Error('six digits and three decimals are a plain number');
        const { dots, across } = simPathLayout(widest);
        expect(Number.isFinite(across)).toBe(true);
        expect(
            dots.every(
                (d) => Number.isFinite(d.x) && Number.isFinite(d.y) && Number.isFinite(d.lift)
            )
        ).toBe(true);
    });
});

describe('simPathLayout', () => {
    it('keeps one scale for both directions and stays inside the drawing', () => {
        const { dots, across, low, high } = simPathLayout([
            { x: 0, z: 0, h: 2 },
            { x: 40, z: 0, h: 6 },
            { x: 40, z: 10, h: 4 },
        ]);
        expect(across).toBe(40);
        expect(low).toBe(2);
        expect(high).toBe(6);
        const [a, b, c] = dots;
        if (!a || !b || !c) throw new Error('three points in, three points out');
        // 40 m along x and 10 m along z are drawn 4 to 1
        expect((b.x - a.x) / (c.y - b.y)).toBeCloseTo(4, 5);
        for (const d of dots) {
            expect(d.x).toBeGreaterThanOrEqual(12);
            expect(d.x).toBeLessThanOrEqual(208);
            expect(d.y).toBeGreaterThanOrEqual(12);
            expect(d.y).toBeLessThanOrEqual(120);
        }
        expect(a.lift).toBe(0);
        expect(b.lift).toBe(1);
        expect(c.lift).toBeCloseTo(0.5, 5);
    });

    it('does not blow a hover up to fill the frame', () => {
        const { dots } = simPathLayout([
            { x: 0, z: 0, h: 2 },
            { x: 0.2, z: 0.1, h: 2 },
            { x: 0.1, z: 0.2, h: 2 },
        ]);
        const xs = dots.map((d) => d.x);
        const ys = dots.map((d) => d.y);
        // 20 cm of drift stays a small knot in the middle
        expect(Math.max(...xs) - Math.min(...xs)).toBeLessThan(15);
        expect(Math.max(...ys) - Math.min(...ys)).toBeLessThan(15);
        expect(xs[0]).toBeGreaterThan(90);
        expect(xs[0]).toBeLessThan(130);
    });

    it('treats a few centimetres of wobble as level flight', () => {
        const wobble = simPathLayout([
            { x: 0, z: 0, h: 5 },
            { x: 5, z: 0, h: 5.01 },
            { x: 10, z: 0, h: 5 },
            { x: 15, z: 0, h: 5.02 },
        ]);
        expect(wobble.level).toBe(true);
        // one width for the whole line: no false steps
        expect(simPathStrokes(wobble.dots).filter(Boolean)).toHaveLength(1);
        const climb = simPathLayout([
            { x: 0, z: 0, h: 5 },
            { x: 5, z: 0, h: 5.6 },
        ]);
        expect(climb.level).toBe(false);
    });
});

describe('simPathStrokes', () => {
    it('gives each stretch the width of its height, in a handful of strokes', () => {
        const { dots } = simPathLayout([
            { x: 0, z: 0, h: 3 },
            { x: 10, z: 0, h: 3 },
            { x: 20, z: 0, h: 3 },
            { x: 30, z: 0, h: 12 },
            { x: 40, z: 0, h: 12 },
        ]);
        const strokes = simPathStrokes(dots);
        expect(strokes).toHaveLength(4);
        // two low stretches in the thinnest stroke, the climb in between, the high one in the thickest
        expect(strokes[0]?.match(/M/g)).toHaveLength(2);
        expect(strokes[2]?.match(/M/g)).toHaveLength(1);
        expect(strokes[3]?.match(/M/g)).toHaveLength(1);
        expect(strokes[1]).toBe('');
    });

    it('stays a handful of strokes for the longest path', () => {
        const { dots } = simPathLayout(
            Array.from({ length: 200 }, (_, i) => ({ x: i, z: (i * 7) % 13, h: i % 9 }))
        );
        const strokes = simPathStrokes(dots);
        expect(strokes).toHaveLength(4);
        expect(strokes.join('').match(/M/g)).toHaveLength(199);
    });
});

describe('SimPathSketch', () => {
    it('draws solid strokes of different widths, an open start ring and an end dot', () => {
        const { container } = render(
            <SimPathSketch
                points={[
                    { x: 0, z: 0, h: 2 },
                    { x: 4.5, z: -3, h: 5.2 },
                    { x: 10, z: -3, h: 5 },
                ]}
            />
        );
        const svg = container.querySelector('svg');
        expect(svg?.getAttribute('role')).toBe('img');
        expect(svg?.getAttribute('aria-label')).toBe(
            'Drawing of the path the learner steered, seen from above'
        );
        const paths = Array.from(container.querySelectorAll('path'));
        expect(paths.length).toBeGreaterThanOrEqual(1);
        expect(paths.length).toBeLessThanOrEqual(4);
        for (const p of paths) {
            // solid ink: overlapping stretches cannot add up
            expect(p.getAttribute('stroke-opacity')).toBeNull();
            expect(p.getAttribute('fill')).toBe('none');
            expect(p.getAttribute('d')).not.toMatch(/NaN|Infinity/);
        }
        expect(new Set(paths.map((p) => p.getAttribute('stroke-width'))).size).toBe(paths.length);
        const circles = Array.from(container.querySelectorAll('circle'));
        expect(circles).toHaveLength(2);
        expect(circles[0]?.getAttribute('fill')).toBe('none');
        expect(container.querySelector('figcaption')?.textContent).toBe(
            'Path seen from above: start ○, end ●. It spans about 10 m. Height from 2 to 5.2 m: a thicker line means higher.'
        );
    });

    it('says one height for level flight', () => {
        const { container } = render(
            <SimPathSketch
                points={[
                    { x: 0, z: 0, h: 1.9 },
                    { x: 0.2, z: 0.1, h: 2.1 },
                    { x: 0.1, z: 0.3, h: 2 },
                ]}
            />
        );
        expect(container.querySelectorAll('path')).toHaveLength(1);
        expect(container.querySelector('figcaption')?.textContent).toBe(
            'Path seen from above: start ○, end ●. It spans about 0.3 m. Height about 2 m.'
        );
    });
});

describe('simFactText', () => {
    it('still prints a state without a path as one line', () => {
        expect(simFactText({ height_m: 12, battery_pct: 71 }, 160)).toBe(
            'height m: 12 · battery pct: 71'
        );
    });
});

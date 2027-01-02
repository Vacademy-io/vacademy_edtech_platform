// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
// three.js is only imported when a hero3d effect actually runs; these tests never start one.
vi.mock('three', () => ({}));

import { sanitizeCustomHtml } from '../-utils/catalogue-html';
import { normalizeEffects, runHtmlPageEffects } from '../-utils/html-page-effects';

describe('page HTML: effect markers', () => {
    it('keeps the data attributes the effects read, and still strips scripts', () => {
        const out = sanitizeCustomHtml(
            '<h1 data-split>Hi</h1><div data-reveal data-tilt data-magnetic data-speed="0.2"></div>' +
                '<b data-count="84.5" data-dec="1">84.5</b><div data-hero3d></div><p data-words>a b</p><script>x()</script>',
            true,
        );
        for (const a of ['data-split', 'data-reveal', 'data-tilt', 'data-magnetic', 'data-speed="0.2"', 'data-count="84.5"', 'data-dec="1"', 'data-hero3d', 'data-words']) {
            expect(out).toContain(a);
        }
        expect(out).not.toMatch(/<script/i);
    });

    it('does not let through other data attributes', () => {
        expect(sanitizeCustomHtml('<div data-evil="1" onclick="x()">a</div>', true)).not.toMatch(/data-evil|onclick/);
    });
});

describe('normalizeEffects', () => {
    it('keeps known names once, drops everything else', () => {
        expect(normalizeEffects(['counters', 'bogus', 'counters', 7, 'tilt'])).toEqual(['counters', 'tilt']);
        expect(normalizeEffects(undefined)).toEqual([]);
        expect(normalizeEffects('counters')).toEqual([]);
    });
});

describe('runHtmlPageEffects', () => {
    let host: HTMLElement;
    beforeEach(() => {
        vi.stubGlobal(
            'IntersectionObserver',
            class {
                observe() {}
                unobserve() {}
                disconnect() {}
            },
        );
        vi.stubGlobal('matchMedia', (q: string) => ({ matches: false, media: q, addEventListener() {}, removeEventListener() {} }));
        host = document.createElement('div');
        host.attachShadow({ mode: 'open' }).innerHTML = '<b data-count="84.5" data-dec="1">84.5</b><div data-reveal>x</div>';
        document.body.appendChild(host);
    });
    afterEach(() => {
        host.remove();
        vi.unstubAllGlobals();
    });

    it('marks the host, starts the counters from zero, and undoes it all on teardown', () => {
        const off = runHtmlPageEffects(host, ['counters', 'scrollReveal']);
        expect(host.classList.contains('fx')).toBe(true);
        expect(host.classList.contains('fx-counters')).toBe(true);
        expect(host.shadowRoot!.querySelector('b')!.textContent).toBe('0.0');
        off();
        expect(host.className).toBe('');
    });

    it('does nothing for visitors who ask for less motion', () => {
        vi.stubGlobal('matchMedia', (q: string) => ({ matches: q.includes('reduce'), media: q }));
        runHtmlPageEffects(host, ['counters']);
        expect(host.className).toBe('');
        expect(host.shadowRoot!.querySelector('b')!.textContent).toBe('84.5');
    });

    it('does nothing when the page lists no effects', () => {
        runHtmlPageEffects(host, []);
        expect(host.className).toBe('');
    });
});

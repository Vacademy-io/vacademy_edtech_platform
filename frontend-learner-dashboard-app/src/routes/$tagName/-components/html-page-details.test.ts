// @vitest-environment jsdom
import { describe, expect, it } from 'vitest';
import { sanitizeCustomHtml } from '../-utils/catalogue-html';

describe('page HTML: native disclosure (FAQ rows)', () => {
    const faq = '<details open class="q"><summary>What is CLAT?</summary><p>An exam.</p></details>';

    it('keeps details, summary and the open attribute in page mode', () => {
        const out = sanitizeCustomHtml(faq, true);
        expect(out).toContain('<details');
        expect(out).toContain('<summary>What is CLAT?</summary>');
        expect(out).toContain('open');
    });

    it('still strips scripts and form controls', () => {
        const out = sanitizeCustomHtml(`${faq}<script>alert(1)</script><form><input name="a"></form>`, true);
        expect(out).not.toMatch(/<script|<form|<input/i);
    });
});

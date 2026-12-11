import { describe, expect, it } from 'vitest';
import { applyBrandFontFallback } from '../brandFontFallback';

const CAIRO = {
    name: 'Cairo',
    href: 'https://fonts.googleapis.com/css2?family=Cairo:wght@400;600;700&display=swap',
};
const page = (body: string, head = '') => `<html><head>${head}</head><body>${body}</body></html>`;

describe('applyBrandFontFallback', () => {
    it('adds fallbacks to a block set to the bare brand font', () => {
        const out = applyBrandFontFallback(
            page('<div style="font-family:Cairo;color:#000;">Hi</div>'),
            CAIRO
        );
        expect(out).toContain(
            '<div class="vac-brand-font" style="font-family:Cairo, Arial, sans-serif;color:#000;">'
        );
    });

    it('handles toolbar <font face> and loads the font for it', () => {
        const out = applyBrandFontFallback(page('<font face="Cairo">Hi</font>'), CAIRO);
        expect(out).toContain('<font class="vac-brand-font" face="Cairo, Arial, sans-serif">');
        expect(out).toContain('family=Cairo:wght@400;600;700&amp;display=swap" rel="stylesheet"');
    });

    it('handles quoted names, !important and existing classes', () => {
        const out = applyBrandFontFallback(
            page(
                `<p class="a" style="font-family: &quot;Cairo&quot;; margin:0">1</p>` +
                    `<p style="font-family:'Cairo' !important">2</p>`
            ),
            CAIRO
        );
        expect(out).toContain(
            '<p class="a vac-brand-font" style="font-family: &quot;Cairo&quot;, Arial, sans-serif; margin:0">'
        );
        expect(out).toContain(`style="font-family:'Cairo', Arial, sans-serif !important"`);
    });

    it('keeps a stack that already has fallbacks and does not repeat the font link', () => {
        const link = `<link href="${CAIRO.href}" rel="stylesheet">`;
        const out = applyBrandFontFallback(
            page('<p style="font-family:Cairo, Tahoma, sans-serif">Hi</p>', link),
            CAIRO
        );
        expect(out).toContain('style="font-family:Cairo, Tahoma, sans-serif"');
        expect(out.match(/fonts\.googleapis/g)).toHaveLength(1);
    });

    it('adds the Outlook rule inside the head and leaves other fonts alone', () => {
        const out = applyBrandFontFallback(
            page('<p style="font-family:Georgia">G</p><p style="font-family:Cairo">C</p>'),
            CAIRO
        );
        expect(out).toContain('<p style="font-family:Georgia">G</p>');
        expect(out.indexOf('<!--[if mso]><style')).toBeLessThan(out.indexOf('</head>'));
        expect(out).toContain('.vac-brand-font { font-family: Arial, sans-serif !important; }');
    });

    it('returns the email untouched when there is nothing to fix', () => {
        const other = page('<p style="font-family:Cairo Play">Cairo</p>');
        expect(applyBrandFontFallback(other, CAIRO)).toBe(other);
        const cairo = page('<p style="font-family:Cairo">Hi</p>');
        expect(applyBrandFontFallback(cairo, null)).toBe(cairo);
        const georgia = page('<p style="font-family:Georgia">Hi</p>');
        expect(applyBrandFontFallback(georgia, { name: 'Georgia', href: '' })).toBe(georgia);
    });
});

import { describe, expect, it } from 'vitest';
import { richEditorWouldDropMarkup } from '../terms-html';

describe('richEditorWouldDropMarkup', () => {
    it('keeps plain paragraphs, lists, emphasis and links in the rich editor', () => {
        expect(richEditorWouldDropMarkup('')).toBe(false);
        expect(richEditorWouldDropMarkup(null)).toBe(false);
        expect(
            richEditorWouldDropMarkup(
                '<p>1. Fees are <strong>non refundable</strong>.</p><ul><li>One</li></ul><br/>' +
                    '<p>Write to <a href="mailto:help@example.com" target="_blank" rel="noopener">us</a>.</p>'
            )
        ).toBe(false);
    });

    it('sends styled text to the HTML box so a class the template styles is not stripped', () => {
        expect(richEditorWouldDropMarkup('<p>Plain.</p><p class="strong">Bold in the PDF.</p>')).toBe(true);
        expect(richEditorWouldDropMarkup('<p style="font-weight:bold">Bold.</p>')).toBe(true);
        expect(richEditorWouldDropMarkup('<a href="#" class="x">link</a>')).toBe(true);
    });

    it('sends tags the editor does not have to the HTML box', () => {
        expect(richEditorWouldDropMarkup('<table><tr><td>Row</td></tr></table>')).toBe(true);
        expect(richEditorWouldDropMarkup('<div>Block</div>')).toBe(true);
        expect(richEditorWouldDropMarkup('<span>Inline</span>')).toBe(true);
    });
});

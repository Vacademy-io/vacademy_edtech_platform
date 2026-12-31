import { describe, expect, it } from 'vitest';
import { quotedValueAround } from '@/components/ai-video-editor/MonacoHtmlEditor';

const LINE =
    '      <a class="pyq-btn" href="#REPLACE_WITH_2026_GS1_URL" target="_blank">GS Paper I</a>';
const valueStart = LINE.indexOf('#REPLACE');
const valueEnd = valueStart + '#REPLACE_WITH_2026_GS1_URL'.length;

describe('quotedValueAround', () => {
    it('returns the whole href value for a cursor inside it', () => {
        const at = valueStart + 5;
        expect(quotedValueAround(LINE, at, at)).toEqual({ start: valueStart, end: valueEnd });
    });

    it('returns the whole value for a double-click that left out the leading #', () => {
        expect(quotedValueAround(LINE, valueStart + 1, valueEnd)).toEqual({
            start: valueStart,
            end: valueEnd,
        });
    });

    it('returns null for a cursor between two attributes', () => {
        const between = LINE.indexOf(' href=');
        expect(quotedValueAround(LINE, between, between)).toBeNull();
    });

    it('returns null for a cursor in the link text', () => {
        const inText = LINE.indexOf('GS Paper I') + 2;
        expect(quotedValueAround(LINE, inText, inText)).toBeNull();
    });
});

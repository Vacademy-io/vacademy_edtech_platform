/**
 * The course setting of the side-by-side quiz translation: the language shown
 * next to quiz questions, or none.
 */
import { describe, it, expect } from 'vitest';
import { parseQuizTranslationSetting } from '../quiz-translation-setting';

describe('quiz translation course setting', () => {
    it('reads the language, or none', () => {
        expect(parseQuizTranslationSetting({ locale: 'hi' })).toEqual({ locale: 'hi' });
        expect(parseQuizTranslationSetting({ locale: ' ' })).toEqual({ locale: null });
        expect(parseQuizTranslationSetting({ locale: null })).toEqual({ locale: null });
        expect(parseQuizTranslationSetting(null)).toEqual({ locale: null });
        expect(parseQuizTranslationSetting('hi')).toEqual({ locale: null });
    });
});

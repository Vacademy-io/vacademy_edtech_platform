/**
 * Which languages a course can be translated into: every language the platform
 * supports, from its own lists (with side-by-side quiz translation on), or the
 * institute's enabled languages (off).
 */
import { describe, it, expect, vi } from 'vitest';

vi.mock('@/services/language-settings', async (importOriginal) => ({
    ...(await importOriginal<typeof import('@/services/language-settings')>()),
    getEnabledLocales: () => ['en', 'fr', 'hi'],
}));
import { SUPPORTED_LOCALES } from '@/i18n/locales';
import { REPORT_LANGUAGES } from '@/services/language-settings';
import {
    CONTENT_TRANSLATION_LANGUAGES,
    getEnabledTranslationTargetOptions,
    getTranslationTargetOptions,
    translationLanguageLabel,
} from '../translation-languages';

const codes = CONTENT_TRANSLATION_LANGUAGES.map((l) => l.code);

describe('translation languages', () => {
    it('are every UI language and every report language, each once, UI languages first', () => {
        expect(codes).toEqual(expect.arrayContaining([...SUPPORTED_LOCALES]));
        expect(codes).toEqual(expect.arrayContaining(REPORT_LANGUAGES.map((l) => l.code)));
        expect(new Set(codes).size).toBe(codes.length);
        expect(codes.slice(0, SUPPORTED_LOCALES.length)).toEqual([...SUPPORTED_LOCALES]);
        CONTENT_TRANSLATION_LANGUAGES.forEach((l) => expect(l.label).toBeTruthy());
    });

    it('offers every language except the content language, not only the enabled ones', () => {
        const options = getTranslationTargetOptions('fr').map((o) => o.value);
        expect(options).not.toContain('fr');
        expect(options).toHaveLength(codes.length - 1);
        expect(options).toEqual(expect.arrayContaining(['en', 'hi', 'ar', 'de', 'sa']));
    });

    it('without quiz translation: only the enabled languages, as before', () => {
        expect(getEnabledTranslationTargetOptions('fr').map((o) => o.value)).toEqual(['en', 'hi']);
    });

    it('labels UI, report-only and unknown codes', () => {
        expect(translationLanguageLabel('fr')).toBe('Français');
        expect(translationLanguageLabel('de')).toBe(
            REPORT_LANGUAGES.find((l) => l.code === 'de')?.label
        );
        expect(translationLanguageLabel('xx')).toBe('xx');
        expect(translationLanguageLabel(null)).toBe('');
    });
});

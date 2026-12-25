/**
 * Languages a course can be translated into: every language the platform
 * supports, built from the existing lists — the UI languages (SUPPORTED_LOCALES)
 * and the report languages (REPORT_LANGUAGES). A language added to either list
 * shows up here with no change. Mirrors the backend ContentTranslationLocales.
 *
 * A language that is not a UI language is shown to learners next to the
 * original quiz question (side-by-side quiz translation), never in place of it.
 */
import { LOCALE_LABELS, SUPPORTED_LOCALES, isSupportedLocale } from '@/i18n/locales';
import { REPORT_LANGUAGES, getEnabledLocales } from '@/services/language-settings';

export interface TranslationLanguageOption {
    _id: string;
    value: string;
    label: string;
}

/** Every content translation language, UI languages first, each once. */
export const CONTENT_TRANSLATION_LANGUAGES: ReadonlyArray<{ code: string; label: string }> = [
    ...SUPPORTED_LOCALES.map((code) => ({ code, label: LOCALE_LABELS[code] })),
    ...REPORT_LANGUAGES,
].filter((language, index, all) => all.findIndex((l) => l.code === language.code) === index);

/** Display name of a translation language; the code itself when unknown. */
export function translationLanguageLabel(locale: string | null | undefined): string {
    if (!locale) return '';
    if (isSupportedLocale(locale)) return LOCALE_LABELS[locale];
    return CONTENT_TRANSLATION_LANGUAGES.find((l) => l.code === locale)?.label ?? locale;
}

/**
 * Without side-by-side quiz translation: the institute's enabled UI languages, except the
 * content's own (learners read a translation in place of the original, in their UI language).
 */
export function getEnabledTranslationTargetOptions(
    sourceLocale: string
): TranslationLanguageOption[] {
    return getEnabledLocales()
        .filter((code) => code !== sourceLocale)
        .map((code) => ({ _id: code, value: code, label: LOCALE_LABELS[code] }));
}

/** What the course can be translated into: every supported language except the content's own. */
export function getTranslationTargetOptions(sourceLocale: string): TranslationLanguageOption[] {
    return CONTENT_TRANSLATION_LANGUAGES.filter((l) => l.code !== sourceLocale).map((l) => ({
        _id: l.code,
        value: l.code,
        label: l.label,
    }));
}

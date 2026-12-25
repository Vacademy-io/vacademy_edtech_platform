/**
 * Institute language configuration — cached locally from the institute
 * settings JSON (setting.LANGUAGE_SETTING.data) by getInstituteDetails.ts,
 * the same way NAMING_SETTING populates the 'namingSettings' key. Written
 * back on save from Settings > Language Settings.
 */
import {
    DEFAULT_LOCALE,
    SUPPORTED_LOCALES,
    isSupportedLocale,
    normalizeLocale,
    type SupportedLocale,
} from '@/i18n/locales';

export const LANGUAGE_SETTING_STORAGE_KEY = 'languageSetting';

/** Shape persisted at LANGUAGE_SETTING.data (snake_case backend contract). */
export interface LanguageSetting {
    default_locale?: string;
    enabled_locales?: string[];
    content_source_locale?: string;
    timezone?: string;
    /** Language AI-written reports and feedback are written in; absent = English. */
    report_language?: string;
}

/**
 * Languages AI-written reports and feedback can be written in (LANGUAGE_SETTING.report_language).
 * Wider than the portal's UI locales: the model writes them, no translation files needed.
 * Only languages the report PDF and the checked copy can draw; same codes as admin-core
 * InstituteReportLanguageService.LANGUAGES.
 */
export const REPORT_LANGUAGES: ReadonlyArray<{ code: string; label: string }> = [
    { code: 'en', label: 'English' },
    { code: 'hi', label: 'हिन्दी (Hindi)' },
    { code: 'sa', label: 'संस्कृतम् (Sanskrit)' },
    { code: 'mr', label: 'मराठी (Marathi)' },
    { code: 'ne', label: 'नेपाली (Nepali)' },
    { code: 'fr', label: 'Français (French)' },
    { code: 'es', label: 'Español (Spanish)' },
    { code: 'de', label: 'Deutsch (German)' },
    { code: 'pt', label: 'Português (Portuguese)' },
    { code: 'it', label: 'Italiano (Italian)' },
    { code: 'id', label: 'Bahasa Indonesia (Indonesian)' },
    { code: 'tr', label: 'Türkçe (Turkish)' },
    { code: 'ru', label: 'Русский (Russian)' },
    { code: 'kk', label: 'Қазақша (Kazakh)' },
];

export const DEFAULT_REPORT_LANGUAGE = 'en';

/** A listed report language code, or English for anything else. */
export function normalizeReportLanguage(value: unknown): string {
    const code = typeof value === 'string' ? value.trim().toLowerCase() : '';
    return REPORT_LANGUAGES.some((l) => l.code === code) ? code : DEFAULT_REPORT_LANGUAGE;
}

/** Reads the cached institute language setting; null when absent/corrupt. */
export function getLanguageSetting(): LanguageSetting | null {
    try {
        const raw = localStorage.getItem(LANGUAGE_SETTING_STORAGE_KEY);
        if (!raw) return null;
        const parsed = JSON.parse(raw);
        return parsed && typeof parsed === 'object' ? (parsed as LanguageSetting) : null;
    } catch {
        return null;
    }
}

export function setLanguageSettingCache(setting: LanguageSetting): void {
    try {
        localStorage.setItem(LANGUAGE_SETTING_STORAGE_KEY, JSON.stringify(setting));
    } catch {
        // Storage full/unavailable — non-fatal, pickers fall back to defaults.
    }
}

export function clearLanguageSettingCache(): void {
    try {
        localStorage.removeItem(LANGUAGE_SETTING_STORAGE_KEY);
    } catch {
        // Non-fatal.
    }
}

/**
 * Locales the language picker should offer, in canonical SUPPORTED_LOCALES
 * order. Uses the institute's enabled_locales when configured; when the
 * institute has no LANGUAGE_SETTING (all existing institutes), defaults to
 * English plus whatever the user currently has selected, so an already-made
 * choice never becomes unselectable.
 */
export function getEnabledLocales(currentLocale?: string): SupportedLocale[] {
    const setting = getLanguageSetting();
    const configured = (setting?.enabled_locales ?? []).filter(isSupportedLocale);

    const enabled = new Set<SupportedLocale>(
        configured.length > 0 ? configured : [DEFAULT_LOCALE]
    );
    if (currentLocale) {
        enabled.add(normalizeLocale(currentLocale));
    }

    return SUPPORTED_LOCALES.filter((locale) => enabled.has(locale));
}

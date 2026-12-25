/**
 * Course setting for the side-by-side quiz translation: the language learners
 * see next to each quiz question. Stored in the course's own settings
 * (package.course_setting, key QUIZ_TRANSLATION_SETTING, data.locale) and read
 * by the learner quiz. Each quiz still has its own "Show translation" switch.
 */
import { getPackageSettingData, savePackageSettingKey } from '@/services/package-settings';

export const QUIZ_TRANSLATION_SETTING_KEY = 'QUIZ_TRANSLATION_SETTING';

export interface QuizTranslationSetting {
    /** Language code ("hi", "de", ...), or null when no translation is shown. */
    locale: string | null;
}

export function parseQuizTranslationSetting(data: unknown): QuizTranslationSetting {
    const locale =
        data && typeof data === 'object' ? (data as Record<string, unknown>).locale : null;
    return { locale: typeof locale === 'string' && locale.trim() ? locale.trim() : null };
}

export async function getQuizTranslationSetting(
    packageId: string
): Promise<QuizTranslationSetting> {
    return parseQuizTranslationSetting(
        await getPackageSettingData(packageId, QUIZ_TRANSLATION_SETTING_KEY)
    );
}

export async function saveQuizTranslationSetting(
    packageId: string,
    setting: QuizTranslationSetting
): Promise<void> {
    await savePackageSettingKey(
        packageId,
        QUIZ_TRANSLATION_SETTING_KEY,
        { locale: setting.locale },
        'Quiz translation'
    );
}

import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import type { AiClassLanguage } from '../../-services/ai-class';

const LANGUAGES: AiClassLanguage[] = ['en', 'hi', 'bn', 'kn'];

/** The words every AI class screen shares: amounts with their unit, and language names. */
export const useAiClassText = () => {
    const { t, i18n } = useTranslation('studyLibraryAiClass');
    return useMemo(() => {
        const number = new Intl.NumberFormat(i18n.language, { maximumFractionDigits: 2 });
        const amount = (key: 'minutes' | 'credits' | 'report.points', count: number) =>
            t(key, { count, value: number.format(count) });
        return {
            t,
            number: (value: number) => number.format(value),
            minutes: (count: number) => amount('minutes', count),
            /** For time that has passed: a few seconds is not "0 minutes". */
            duration: (count: number) =>
                count < 1 ? t('lessThanMinute') : amount('minutes', count),
            credits: (count: number) => amount('credits', count),
            points: (count: number) => amount('report.points', count),
            language: (code?: string | null) => {
                const known = LANGUAGES.find((language) => language === code);
                return known ? t(`languages.${known}`) : code ?? '';
            },
        };
    }, [t, i18n.language]);
};

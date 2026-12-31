import type { TFunction } from 'i18next';

/** Canonical metric explanations, shared across the report views. */
export const buildMetricInfo = (t: TFunction) =>
    ({
        courseCompleted: t('studyLibraryReportsMetricInfo:courseCompleted'),
        timeSpentAvg: t('studyLibraryReportsMetricInfo:timeSpentAvg'),
        concentration: t('studyLibraryReportsMetricInfo:concentration'),
        leaderboard: t('studyLibraryReportsMetricInfo:leaderboard'),
    }) as const;

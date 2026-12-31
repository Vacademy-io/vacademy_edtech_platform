import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { SectionCard } from '@/components/design-system/section-card';
import { Stat, statColumns, StatStrip } from '@/components/design-system/stat-strip';
import type { LiveSessionReport } from '../../-services/utils';

interface FeedbackStatsProps {
    data: LiveSessionReport[];
    feedbackConfig: any;
}

export function FeedbackStats({ data, feedbackConfig }: FeedbackStatsProps) {
    const { t } = useTranslation('studyLibraryFeedbackStats');
    const stats = useMemo(() => {
        if (!feedbackConfig?.enabled || !feedbackConfig?.questions?.length) {
            return null;
        }

        const questions = feedbackConfig.questions;
        const totalSubmissions = data.filter((s) => s.feedbackDetails).length;
        
        const questionStats = questions.map((q: any) => {
            const isStarRating = q.type === 'star_rating';
            let sum = 0;
            let count = 0;
            let lowRatingsCount = 0; // rating < 3
            const textResponses: Array<{ name: string; response: string }> = [];

            data.forEach((student) => {
                if (student.feedbackDetails) {
                    try {
                        const parsed = JSON.parse(student.feedbackDetails);
                        const value = parsed[q.id];
                        if (value !== undefined) {
                            if (isStarRating) {
                                const num = parseFloat(value);
                                if (!isNaN(num)) {
                                    sum += num;
                                    count++;
                                    if (num < 3) lowRatingsCount++;
                                }
                            } else {
                                if (String(value).trim().length > 0) {
                                    textResponses.push({
                                        name: student.fullName,
                                        response: String(value),
                                    });
                                }
                            }
                        }
                    } catch (e) {
                        // ignore
                    }
                }
            });

            return {
                ...q,
                average: count > 0 ? (sum / count).toFixed(1) : '0.0',
                count,
                lowRatingsCount,
                textResponses,
            };
        });

        return {
            totalSubmissions,
            questionStats,
        };
    }, [data, feedbackConfig]);

    if (!stats || stats.totalSubmissions === 0) {
        return null;
    }

    const ratings = stats.questionStats.filter((q: any) => q.type === 'star_rating');
    const written = stats.questionStats.filter((q: any) => q.type === 'text');

    return (
        <SectionCard
            title={t('learnerFeedbackStats')}
            description={t('totalResponsesCollected', { count: stats.totalSubmissions })}
            flush
        >
            {ratings.length > 0 && (
                <StatStrip columns={statColumns(ratings.length)} compact>
                    {ratings.map((q: any) => (
                        <Stat
                            key={q.id}
                            label={q.label}
                            value={
                                <>
                                    {q.average}
                                    <span className="text-body font-normal text-neutral-500">
                                        {' '}
                                        / {q.max_stars || 5}
                                    </span>
                                </>
                            }
                            hint={
                                <>
                                    {t('ratingsCount', { count: q.count })}
                                    {q.lowRatingsCount > 0 && (
                                        <span className="ms-1.5 text-danger-600">
                                            {t('lowRatingsCount', { count: q.lowRatingsCount })}
                                        </span>
                                    )}
                                </>
                            }
                        />
                    ))}
                </StatStrip>
            )}
            {written.map((q: any) => (
                <div
                    key={q.id}
                    className="border-t border-neutral-200 px-4 py-3.5 first:border-t-0 md:px-5"
                >
                    <h3 className="text-body font-semibold text-neutral-900">{q.label}</h3>
                    {q.textResponses.length > 0 ? (
                        <ul className="mt-1 max-h-72 divide-y divide-neutral-100 overflow-y-auto">
                            {q.textResponses.map((answer: any, idx: number) => (
                                <li key={idx} className="py-2">
                                    <p className="text-pretty text-body text-neutral-900">
                                        {answer.response}
                                    </p>
                                    <p className="text-caption text-neutral-600">{answer.name}</p>
                                </li>
                            ))}
                        </ul>
                    ) : (
                        <p className="mt-1 text-body text-neutral-600">
                            {t('noWrittenResponsesYet')}
                        </p>
                    )}
                </div>
            ))}
        </SectionCard>
    );
}

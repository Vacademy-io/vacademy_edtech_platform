import { useTranslation } from 'react-i18next';
import type { CourseCertificateDashboard } from '../../-services/course-certificates';
import { Stat, StatStrip, StatStripSkeleton } from '@/components/design-system/stat-strip';

interface CertificateStatsCardsProps {
    data: CourseCertificateDashboard | undefined;
    isLoading: boolean;
}

export const CertificateStatsCards = ({ data, isLoading }: CertificateStatsCardsProps) => {
    const { t } = useTranslation('studyLibraryCertificateStatsCards');
    const { t: tCriteria } = useTranslation('studyLibraryCertificateCriteria');

    if (isLoading) return <StatStripSkeleton count={5} />;

    if (!data) return null;

    const threshold = data.threshold_percent;
    // The "close to the threshold" band the spec asked for: within 10 points
    // below the bar, e.g. 70-79 when the threshold is 80.
    const nearFloor = Math.max(0, threshold - 10);
    // Under a test-score rule the backend counts "awaiting" as "meets the whole
    // rule" and "near" as one test short (or close to the average bar).
    const scoreRule = !!data.criteria_mode && data.criteria_mode !== 'PROGRESS';

    const cards = [
        {
            title: t('totalEnrolled.title'),
            value: data.total_enrolled,
            subtitle: t('totalEnrolled.subtitle'),
        },
        {
            title: t('certificatesGenerated.title'),
            value: data.certificates_generated,
            subtitle: t('certificatesGenerated.subtitle'),
        },
        {
            title: t('certificatesPending.title'),
            value: data.certificates_pending,
            subtitle: t('certificatesPending.subtitle'),
        },
        {
            title: t('awaitingGeneration.title'),
            value: data.completed_awaiting_certificate,
            subtitle: scoreRule
                ? tCriteria('stats.awaitingSubtitle')
                : t('awaitingGeneration.subtitle', { threshold }),
        },
        {
            title: scoreRule ? tCriteria('stats.closeTitle') : t('closeToThreshold.title'),
            value: data.near_threshold,
            subtitle: scoreRule
                ? data.pass_rule === 'AVERAGE'
                    ? tCriteria('stats.closeSubtitleAverage')
                    : tCriteria('stats.closeSubtitleTests')
                : t('closeToThreshold.subtitle', {
                      nearFloor,
                      thresholdMinusOne: threshold - 1,
                  }),
        },
    ];

    return (
        <StatStrip columns={5}>
            {cards.map((card) => (
                <Stat
                    key={card.title}
                    label={card.title}
                    value={card.value}
                    hint={card.subtitle}
                />
            ))}
        </StatStrip>
    );
};

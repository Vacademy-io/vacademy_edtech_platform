import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { useBarClosed } from '../-services/bar-closed';
import { REVIEW_LEAVES_APP, useYearReview } from '../-services/year-review';
import { SectionCard } from '@/components/design-system/section-card';

/** The way into the institute's review once the bar above the page is closed. Renders nothing for an institute without one. */
export function YearReviewDashboardCard() {
    const { t, ready } = useTranslation('yearReview');
    const navigate = useNavigate();
    const [barClosed] = useBarClosed();
    const { data: review } = useYearReview(barClosed && new Date() < REVIEW_LEAVES_APP);
    if (!barClosed || !review || !ready) return null;
    const { hero } = review.review;

    return (
        <SectionCard
            title={t('card.title', { year: String(review.year) })}
            description={t('card.text', { value: hero.value, title: hero.title })}
            bodyClassName="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between"
        >
            <MyButton
                buttonType="primary"
                scale="medium"
                className="shrink-0"
                onClick={() => void navigate({ to: '/year-review' })}
            >
                {t('card.open')}
            </MyButton>
        </SectionCard>
    );
}

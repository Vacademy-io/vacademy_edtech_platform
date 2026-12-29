import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { Card } from '@/components/ui/card';
import { useBarClosed } from '../-services/bar-closed';
import { REVIEW_LEAVES_APP, useYearReview } from '../-services/year-review';

/** The way into the institute's review once the bar above the page is closed. Renders nothing for an institute without one. */
export function YearReviewDashboardCard() {
    const { t, ready } = useTranslation('yearReview');
    const navigate = useNavigate();
    const [barClosed] = useBarClosed();
    const { data: review } = useYearReview(barClosed && new Date() < REVIEW_LEAVES_APP);
    if (!barClosed || !review || !ready) return null;
    const { hero } = review.review;

    return (
        <Card className="flex flex-col gap-4 p-5 sm:flex-row sm:items-center sm:justify-between">
            <div className="min-w-0">
                <h2 className="text-title font-semibold text-neutral-700">
                    {t('card.title', { year: String(review.year) })}
                </h2>
                <p className="mt-1 text-body text-neutral-500">
                    {t('card.text', { value: hero.value, title: hero.title })}
                </p>
            </div>
            <MyButton
                buttonType="primary"
                scale="medium"
                className="shrink-0"
                onClick={() => void navigate({ to: '/year-review' })}
            >
                {t('card.open')}
            </MyButton>
        </Card>
    );
}

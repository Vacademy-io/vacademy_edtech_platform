import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { Card } from '@/components/ui/card';
import { useYearReview } from '../-services/year-review';

/** From this day the 2026 review leaves the dashboard; its page stays. */
const LAST_DAY = new Date(2027, 1, 1);

/** The way into the institute's review. Renders nothing for an institute without one. */
export function YearReviewDashboardCard() {
    const { t, ready } = useTranslation('yearReview');
    const navigate = useNavigate();
    const { data: review } = useYearReview(new Date() < LAST_DAY);
    if (!review || !ready) return null;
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

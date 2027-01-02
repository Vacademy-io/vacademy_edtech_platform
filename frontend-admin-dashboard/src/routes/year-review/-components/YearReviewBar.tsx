import { Link, useRouterState } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { X } from '@phosphor-icons/react';
import { isCallerSubOrgAdmin } from '@/lib/auth/facultyAccessUtils';
import { getRolesForCurrentInstitute } from '@/lib/auth/instituteUtils';
import { useBarClosed } from '../-services/bar-closed';
import { REVIEW_LEAVES_APP, useYearReview } from '../-services/year-review';

/**
 * A strip under the top bar of every page: the way into the institute's review. Renders nothing
 * for an institute without one, and for staff the review is not open to (they do not ask).
 */
export function YearReviewBar() {
    const onReview = useRouterState({
        select: (state) => state.location.pathname.startsWith('/year-review'),
    });
    const [closed, close] = useBarClosed();
    const wanted =
        !closed &&
        !onReview &&
        new Date() < REVIEW_LEAVES_APP &&
        getRolesForCurrentInstitute().includes('ADMIN') &&
        !isCallerSubOrgAdmin();
    const { data: review } = useYearReview(wanted);
    if (!wanted || !review) return null;
    return <Bar year={String(review.year)} onClose={close} />;
}

/** On its own, so that the texts are loaded only where there is a review. */
function Bar({ year, onClose }: { year: string; onClose: () => void }) {
    const { t, ready } = useTranslation('yearReview');
    if (!ready) return null;

    return (
        <section
            aria-label={t('card.title', { year })}
            className="flex items-center gap-3 border-b border-primary-200 bg-primary-50 px-4 py-1 text-body text-neutral-700"
        >
            <div className="flex min-w-0 flex-1 flex-wrap items-center gap-x-3">
                <span className="font-semibold">{t('card.title', { year })}</span>
                <Link
                    to="/year-review"
                    className="inline-flex min-h-9 items-center font-semibold underline underline-offset-4"
                >
                    {t('card.open')}
                </Link>
            </div>
            <button
                type="button"
                onClick={onClose}
                aria-label={t('bar.close')}
                className="inline-flex size-9 shrink-0 items-center justify-center rounded-md hover:bg-primary-100"
            >
                <X size={16} />
            </button>
        </section>
    );
}

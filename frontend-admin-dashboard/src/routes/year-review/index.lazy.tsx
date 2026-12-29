import { useEffect } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { Helmet } from 'react-helmet';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { LearnerStories } from './-components/LearnerStories';
import { ReviewPage } from './-components/ReviewPage';
import { useYearReview } from './-services/year-review';

export const Route = createLazyFileRoute('/year-review/')({
    component: YearReviewPage,
});

function YearReviewPage() {
    return (
        // Clipped, not hidden: a hidden overflow would keep the list of chapters from sticking.
        <LayoutContainer className="overflow-x-clip">
            <YearReviewContent />
        </LayoutContainer>
    );
}

function YearReviewContent() {
    const { t, ready } = useTranslation('yearReview');
    const { setNavHeading } = useNavHeadingStore();
    const { data: review, isLoading, isError, refetch } = useYearReview();

    useEffect(() => {
        setNavHeading(<h1 className="text-h3 font-semibold">{t('pageTitle')}</h1>);
    }, [setNavHeading, t]);

    if (isLoading || !ready) {
        return (
            <div className="mx-auto flex w-full max-w-5xl flex-col gap-6" aria-busy="true">
                <Skeleton className="h-44 w-full rounded-xl" />
                <Skeleton className="h-20 w-full rounded-xl" />
                <Skeleton className="h-72 w-full rounded-xl" />
            </div>
        );
    }
    if (!review) {
        const message = isError ? 'failed' : 'empty';
        return (
            <div className="flex flex-col items-center gap-2 py-20 text-center">
                <h2 className="text-title font-semibold text-neutral-700">
                    {t(`${message}.title`)}
                </h2>
                <p className="text-body text-neutral-500">{t(`${message}.text`)}</p>
                {isError && (
                    <MyButton
                        buttonType="secondary"
                        className="mt-2"
                        onClick={() => void refetch()}
                    >
                        {t('failed.retry')}
                    </MyButton>
                )}
            </div>
        );
    }
    return (
        <>
            <Helmet>
                <title>{t('pageTitle')}</title>
            </Helmet>
            <div
                className={cn(
                    'mx-auto flex w-full flex-col gap-10 pb-16',
                    review.review.detail ? 'max-w-6xl' : 'max-w-5xl'
                )}
            >
                <ReviewPage
                    review={review.review}
                    theme={review.learners.theme}
                    year={review.year}
                />
                <LearnerStories review={review} />
            </div>
        </>
    );
}

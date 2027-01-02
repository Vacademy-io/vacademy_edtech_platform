import { Suspense, useEffect, type ReactNode } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { useSuspenseQuery } from '@tanstack/react-query';
import { Helmet } from 'react-helmet';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { PageHeader } from '@/components/design-system/page-header';
import { useInstituteQuery } from '@/services/student-list-section/getInstituteDetails';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import RealTimeActiveUsersWidget from '../dashboard/-components/analytics-widgets/RealTimeActiveUsersWidget';
import UserActivitySummaryWidget from '../dashboard/-components/analytics-widgets/UserActivitySummaryWidget';
import DailyActivityTrendWidget from '../dashboard/-components/analytics-widgets/DailyActivityTrendWidget';
import HourlyActivityWidget from '../dashboard/-components/analytics-widgets/HourlyActivityWidget';
import CurrentlyActiveUsersWidget from '../dashboard/-components/analytics-widgets/CurrentlyActiveUsersWidget';
import MostActiveUsersWidget from '../dashboard/-components/analytics-widgets/MostActiveUsersWidget';

export const Route = createLazyFileRoute('/learner-insights/')({
    component: LearnerInsightsPage,
});

/** One widget still loading must not hold back the others. */
const Block = ({ children }: { children: ReactNode }) => (
    <Suspense fallback={<DashboardLoader />}>{children}</Suspense>
);

function LearnerInsightsPage() {
    const setNavHeading = useNavHeadingStore((state) => state.setNavHeading);
    const { data: instituteDetails } = useSuspenseQuery(useInstituteQuery());
    const instituteId = instituteDetails?.id || '';

    useEffect(() => {
        setNavHeading('Learner insights');
    }, [setNavHeading]);

    return (
        <LayoutContainer>
            <Helmet>
                <title>Learner insights</title>
                <meta
                    name="description"
                    content="Who is studying now, and how much time learners spend."
                />
            </Helmet>

            <div className="flex flex-col gap-5">
                <PageHeader
                    title="Learner insights"
                    description="Who is studying now, and how much time learners spend."
                />

                <div className="grid gap-5 md:grid-cols-2">
                    <Block>
                        <RealTimeActiveUsersWidget instituteId={instituteId} />
                    </Block>
                    <Block>
                        <UserActivitySummaryWidget instituteId={instituteId} />
                    </Block>
                </div>

                <Block>
                    <CurrentlyActiveUsersWidget instituteId={instituteId} />
                </Block>

                <div className="grid gap-5 md:grid-cols-2">
                    <Block>
                        <DailyActivityTrendWidget instituteId={instituteId} />
                    </Block>
                    <Block>
                        <HourlyActivityWidget instituteId={instituteId} />
                    </Block>
                </div>

                <Block>
                    <MostActiveUsersWidget instituteId={instituteId} />
                </Block>
            </div>
        </LayoutContainer>
    );
}

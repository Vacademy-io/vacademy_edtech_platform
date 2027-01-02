import { createLazyFileRoute } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useEffect } from 'react';
import { Helmet } from 'react-helmet';
import { useInstituteQuery } from '@/services/student-list-section/getInstituteDetails';
import { useSuspenseQuery } from '@tanstack/react-query';

// Analytics Widgets
import RealTimeActiveUsersWidget from './dashboard/-components/analytics-widgets/RealTimeActiveUsersWidget';
import CurrentlyActiveUsersWidget from './dashboard/-components/analytics-widgets/CurrentlyActiveUsersWidget';
import UserActivitySummaryWidget from './dashboard/-components/analytics-widgets/UserActivitySummaryWidget';
import DailyActivityTrendWidget from './dashboard/-components/analytics-widgets/DailyActivityTrendWidget';
import HourlyActivityWidget from './dashboard/-components/analytics-widgets/HourlyActivityWidget';
import MostActiveUsersWidget from './dashboard/-components/analytics-widgets/MostActiveUsersWidget';
import DeviceUsageWidget from './dashboard/-components/analytics-widgets/DeviceUsageWidget';
import ServiceUsageWidget from './dashboard/-components/analytics-widgets/ServiceUsageWidget';
import { PageHeader } from '@/components/design-system/page-header';

export const Route = createLazyFileRoute('/learner-insights')({
    component: LearnerInsightsPage,
});

function LearnerInsightsPage() {
    return (
        <LayoutContainer>
            <LearnerInsightsComponent />
        </LayoutContainer>
    );
}

function LearnerInsightsComponent() {
    const { setNavHeading } = useNavHeadingStore();
    const { data: instituteDetails } = useSuspenseQuery(useInstituteQuery());
    const instituteId = instituteDetails?.id || '';

    useEffect(() => {
        setNavHeading('Learner Live Activities');
    }, [setNavHeading]);

    return (
        <>
            <Helmet>
                <title>Learner Live Activities</title>
                <meta
                    name="description"
                    content="Real-time analytics and insights about learner activities and engagement."
                />
            </Helmet>

            <PageHeader
                title="Learner Live Activities"
                description="Monitor real-time learner engagement and activity patterns across your institute."
                className="mb-5"
            />

            <div className="flex w-full flex-col gap-5">
                {/* Now, and today so far */}
                <div className="grid grid-cols-1 gap-5 lg:grid-cols-3">
                    <RealTimeActiveUsersWidget instituteId={instituteId} />
                    <div className="lg:col-span-2">
                        <UserActivitySummaryWidget instituteId={instituteId} />
                    </div>
                </div>

                {/* Who */}
                <div className="grid grid-cols-1 gap-5 lg:grid-cols-2">
                    <CurrentlyActiveUsersWidget instituteId={instituteId} />
                    <MostActiveUsersWidget instituteId={instituteId} />
                </div>

                {/* When */}
                <div className="grid grid-cols-1 gap-5 lg:grid-cols-2">
                    <DailyActivityTrendWidget instituteId={instituteId} />
                    <HourlyActivityWidget instituteId={instituteId} />
                </div>

                {/* On what */}
                <div className="grid grid-cols-1 gap-5 lg:grid-cols-2">
                    <DeviceUsageWidget instituteId={instituteId} />
                    <ServiceUsageWidget instituteId={instituteId} />
                </div>
            </div>
        </>
    );
}

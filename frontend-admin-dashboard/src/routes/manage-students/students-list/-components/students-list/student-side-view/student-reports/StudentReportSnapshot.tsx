import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useBrandColor } from '@/components/common/report-visuals/palette';
import { getStudentReportSnapshotQuery } from '@/services/student-report-snapshot';
import { ProfileError, ProfileSkeleton } from '../profile-ui';
import { buildLearnerReport } from './learner-report-model';
import {
    AttendanceBlock,
    LearnerHero,
    LearnerTiles,
    MistakesBlock,
    ProgressBlock,
    SubjectsBlock,
    ThinkingBlock,
    TopicsBlock,
    TrendBlock,
} from './LearnerReportBlocks';
import {
    LearnerDailyTimeBlock,
    LearnerJourneyBlock,
    LearnerPointsBlock,
} from './LearnerJourneyBlocks';

/**
 * The learner report on the Reports tab: hero result, tiles and the charts of the printable
 * report, for the picked batch and dates. "Generate report" opens the same data as A4 pages.
 */
export const StudentReportSnapshot = ({
    userId,
    instituteId,
    batchId,
    range,
    learnerName,
    packageSessionIds = [],
    assessmentIds,
    liveSessionIds,
}: {
    userId: string;
    instituteId: string;
    batchId?: string;
    range: { start: string; end: string } | null;
    learnerName?: string | null;
    /** Only these assessments; none means all of them. */
    assessmentIds?: string[];
    /** Only classes of these live sessions; none means all of them. */
    liveSessionIds?: string[];
    /** The learner batches; daily time covers the picked one, or all of them. */
    packageSessionIds?: string[];
}) => {
    const { data, isLoading, isError, refetch } = useQuery({
        ...getStudentReportSnapshotQuery({
            userId,
            instituteId,
            batchId,
            startDate: range?.start ?? '',
            endDate: range?.end ?? '',
            assessmentIds,
            liveSessionIds,
        }),
        placeholderData: (previous) => previous,
    });
    const brand = useBrandColor(data?.institute?.theme_color);
    const m = useMemo(() => (data ? buildLearnerReport(data, learnerName) : null), [data, learnerName]);

    if (!range) {
        return (
            <p className="text-xs text-neutral-500">Pick a start and end date to see the report.</p>
        );
    }
    if (isLoading) return <ProfileSkeleton blocks={3} />;
    if (isError || !data || !m) {
        return (
            <ProfileError
                title="Couldn't load the report"
                hint="Check the dates and try again."
                onRetry={() => refetch()}
            />
        );
    }

    const props = { m, brand };
    return (
        <div className="flex flex-col gap-3">
            <LearnerHero
                {...props}
                compact
                logo={{ url: data.institute?.logo_url, name: data.institute?.name }}
            />
            <LearnerTiles {...props} narrow />
            <SubjectsBlock {...props} />
            <TrendBlock {...props} />
            <LearnerJourneyBlock userId={userId} brand={brand} range={range} snapshot={data} />
            <LearnerPointsBlock userId={userId} instituteId={instituteId} brand={brand} />
            <LearnerDailyTimeBlock
                userId={userId}
                packageSessionIds={batchId ? [batchId] : packageSessionIds}
                brand={brand}
                range={range}
                firstName={m.firstName}
            />
            <TopicsBlock {...props} />
            <MistakesBlock {...props} />
            <AttendanceBlock {...props} />
            <ProgressBlock {...props} />
            <ThinkingBlock {...props} />
        </div>
    );
};

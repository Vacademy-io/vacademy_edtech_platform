import { useEffect, useMemo, useState, type ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { format, parseISO } from 'date-fns';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { MultiSelect } from '@/components/design-system/multi-select';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { PeriodChart } from '@/components/common/report-visuals/charts';
import { minutesLabel, useBrandColor } from '@/components/common/report-visuals/palette';
import {
    DEFAULT_TIMELINE,
    ReportTimelineFilter,
    resolveTimeline,
    type TimelineValue,
} from '@/components/common/report-timeline-filter';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { Dialog, DialogContent, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { StudentGamification } from '@/routes/manage-students/students-list/-components/students-list/student-side-view/student-gamification/student-gamification';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { BadgeVisual } from '@/routes/settings/-constants/badge-icon-map';
import { getBadgesRewardsConfig } from '@/routes/settings/-services/badges-settings';
import { useBatchOptions } from '@/routes/study-library/reports/-components/batchMultiSelect';
import {
    BadgeIcons,
    RankCell,
} from '@/routes/study-library/reports/-components/leaderboard/LeaderboardReports';
import {
    getGamificationOverviewQuery,
    type GamificationOverview as Overview,
} from '@/services/gamification-overview';
import {
    getCourseLeaderboardAdmin,
    getInstituteLeaderboardAdmin,
    type LeaderboardEntry,
    type LeaderboardMetric,
    type LeaderboardWindow,
} from '@/services/leaderboard';
import { BarRow } from '@/components/design-system/bar-row';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { PageTitle } from '@/components/design-system/page-header';
import { SectionCard } from '@/components/design-system/section-card';
import { Segmented } from '@/components/design-system/segmented';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';

const WHOLE_INSTITUTE = '__institute__';

const niceDate = (iso: string | null) => {
    if (!iso) return '';
    const d = new Date(iso);
    return Number.isNaN(d.getTime()) ? '' : format(d, 'd MMM yyyy');
};

const periodLabel = (start: string, granularity: Overview['granularity']) =>
    format(parseISO(start), granularity === 'MONTH' ? 'MMM yy' : 'd MMM');

const periodTitle = (start: string, end: string) =>
    start === end
        ? format(parseISO(start), 'd MMM yyyy')
        : `${format(parseISO(start), 'd MMM')} to ${format(parseISO(end), 'd MMM yyyy')}`;

const LearnerRow = ({
    label,
    value,
    onOpen,
    children,
}: {
    label: string;
    value: string;
    onOpen?: () => void;
    children?: ReactNode;
}) => (
    <li>
        <button
            type="button"
            disabled={!onOpen}
            onClick={onOpen}
            className="flex w-full items-center gap-3 rounded-lg px-3 py-2 text-left enabled:hover:bg-neutral-50"
        >
            {children}
            <span className="min-w-0 flex-1 truncate text-sm font-medium text-neutral-700">{label}</span>
            <span className="shrink-0 text-sm font-semibold tabular-nums text-neutral-800">{value}</span>
        </button>
    </li>
);

const TrendsBlock = ({ data, brand }: { data: Overview; brand: string }) => {
    const series = (pick: (p: Overview['periods'][number]) => number) =>
        data.periods.map((p) => ({
            key: p.start,
            label: periodLabel(p.start, data.granularity),
            title: periodTitle(p.start, p.end),
            value: pick(p),
        }));
    const maxSource = Math.max(1, ...data.sources.map((s) => s.points));
    const maxEarner = Math.max(1, ...data.topEarners.map((e) => e.points));
    return (
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
            <SectionCard title="Points earned">
                <PeriodChart data={series((p) => p.points)} brand={brand} valueLabel="Points" />
            </SectionCard>
            <SectionCard title="Badges earned">
                <PeriodChart data={series((p) => p.badges)} brand={brand} valueLabel="Badges" />
            </SectionCard>
            {data.topEarners.length > 0 && (
                <SectionCard title="Top earners">
                    {data.topEarners.map((e) => (
                        <BarRow
                            key={e.userId}
                            label={e.fullName}
                            value={e.points}
                            max={maxEarner}
                        />
                    ))}
                </SectionCard>
            )}
            {data.sources.length > 0 && (
                <SectionCard title="Where points come from">
                    {data.sources.map((s) => (
                        <BarRow key={s.key} label={s.label} value={s.points} max={maxSource} />
                    ))}
                </SectionCard>
            )}
        </div>
    );
};

const BadgesBlock = ({
    data,
    onOpenLearner,
}: {
    data: Overview;
    onOpenLearner: (learner: { userId: string; name: string }) => void;
}) => {
    const { data: config } = useQuery({
        queryKey: ['BADGES_REWARDS_CONFIG'],
        queryFn: getBadgesRewardsConfig,
        staleTime: 5 * 60_000,
    });
    const earned = new Set(data.badges.map((b) => b.name));
    const descriptions = new Map((config?.badges ?? []).map((b) => [b.name, b.description]));
    const notEarned = (config?.badges ?? []).filter(
        (b) => b.enabled !== false && !b.hidden && !earned.has(b.name)
    );
    return (
        <SectionCard title="Badges" bodyClassName="flex flex-col gap-5">
            {data.badgesAwarded === 0 && (
                <p className="text-body text-neutral-600">No badges earned in these dates</p>
            )}
            {data.badges.length > 0 && (
                <ul className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-3">
                    {data.badges.map((b) => (
                        <li
                            key={`${b.name}-${b.icon}`}
                            className="flex items-center gap-3 py-1"
                        >
                            <BadgeVisual icon={b.icon ?? 'Trophy'} size={56} className="shrink-0 text-warning-500" />
                            <div className="flex min-w-0 flex-col gap-0.5">
                                <span className="truncate text-sm font-semibold text-neutral-800" title={b.name}>
                                    {b.name}
                                </span>
                                {descriptions.get(b.name) && (
                                    <span className="line-clamp-2 text-xs text-neutral-500">
                                        {descriptions.get(b.name)}
                                    </span>
                                )}
                                <span className="text-xs font-medium text-neutral-600">
                                    {b.learners.toLocaleString()} learner{b.learners === 1 ? '' : 's'}
                                </span>
                            </div>
                        </li>
                    ))}
                </ul>
            )}
            {notEarned.length > 0 && (
                <div className="flex flex-col gap-2">
                    <h3 className="text-body font-semibold text-neutral-900">
                        Not earned in these dates
                    </h3>
                    <ul className="grid grid-cols-1 gap-x-4 gap-y-3 sm:grid-cols-2 xl:grid-cols-4">
                        {notEarned.map((b) => (
                            <li key={b.id} className="flex items-center gap-2">
                                <span className="shrink-0 opacity-40 grayscale">
                                    <BadgeVisual icon={b.icon} size={32} className="text-neutral-500" />
                                </span>
                                <div className="flex min-w-0 flex-col">
                                    <span className="truncate text-xs font-semibold text-neutral-700">{b.name}</span>
                                    <span className="truncate text-2xs text-neutral-500" title={b.description}>
                                        {b.description}
                                    </span>
                                </div>
                            </li>
                        ))}
                    </ul>
                </div>
            )}
            {data.recentBadges.length > 0 && (
                <div className="flex flex-col gap-1">
                    <h3 className="text-body font-semibold text-neutral-900">Latest badges</h3>
                    <ul className="grid grid-cols-1 gap-x-4 lg:grid-cols-2">
                        {data.recentBadges.map((r) => (
                            <LearnerRow
                                key={`${r.userId}-${r.badgeName}-${r.awardedAt}`}
                                label={r.fullName}
                                value={niceDate(r.awardedAt)}
                                onOpen={() => onOpenLearner({ userId: r.userId, name: r.fullName })}
                            >
                                <BadgeVisual
                                    icon={r.badgeIcon ?? 'Trophy'}
                                    size={28}
                                    className="shrink-0 text-warning-500"
                                />
                                <span className="w-32 shrink-0 truncate text-xs text-neutral-500" title={r.badgeName}>
                                    {r.badgeName}
                                </span>
                            </LearnerRow>
                        ))}
                    </ul>
                </div>
            )}
        </SectionCard>
    );
};

const LeaderboardBlock = ({
    batchOptions,
    batchTerm,
    picked,
    onOpenLearner,
}: {
    batchOptions: { value: string; label: string }[];
    batchTerm: string;
    picked: string[];
    onOpenLearner: (learner: { userId: string; name: string }) => void;
}) => {
    const [scope, setScope] = useState(WHOLE_INSTITUTE);
    const [metric, setMetric] = useState<LeaderboardMetric>('POINTS');
    const [period, setPeriod] = useState<LeaderboardWindow>('ALL');
    const [firstPicked] = picked;
    const onlyPicked = picked.length === 1 ? firstPicked : undefined;

    // The leaderboard ranks one batch or the institute, so it follows a single picked batch.
    useEffect(() => {
        if (onlyPicked) setScope(onlyPicked);
    }, [onlyPicked]);

    const effectiveWindow = metric === 'POINTS' ? period : 'ALL';
    const { data, isLoading, isError, refetch } = useQuery({
        queryKey: ['GAMIFICATION_LEADERBOARD', scope, metric, effectiveWindow],
        queryFn: () =>
            scope === WHOLE_INSTITUTE
                ? getInstituteLeaderboardAdmin({ metric, window: effectiveWindow })
                : getCourseLeaderboardAdmin(scope, { metric, window: effectiveWindow }),
        staleTime: 60_000,
    });
    const entries = data?.entries ?? [];
    const score = (e: LeaderboardEntry) =>
        metric === 'POINTS' ? e.points.toLocaleString() : minutesLabel(e.points);
    return (
        <SectionCard
            title="Leaderboard"
            description={
                data && data.totalLearners > 0
                    ? `${data.totalLearners.toLocaleString()} learner${data.totalLearners === 1 ? '' : 's'} ranked`
                    : undefined
            }
            actions={
                <>
                    <Segmented
                        label="Ranked by"
                        value={metric}
                        onChange={setMetric}
                        options={[
                            { value: 'POINTS', label: 'Points' },
                            { value: 'ACTIVITY', label: 'Learning time' },
                        ]}
                    />
                    {metric === 'POINTS' && (
                        <Segmented
                            label="Period"
                            value={period}
                            onChange={setPeriod}
                            options={[
                                { value: 'ALL', label: 'All time' },
                                { value: 'WEEK', label: 'This week' },
                            ]}
                        />
                    )}
                </>
            }
            bodyClassName="flex flex-col gap-3"
        >
            <SearchableSelect
                options={[{ label: 'Whole institute', value: WHOLE_INSTITUTE }, ...batchOptions]}
                value={scope}
                onChange={setScope}
                placeholder="Whole institute"
                searchPlaceholder={`Search ${batchTerm.toLowerCase()}`}
                triggerClassName="h-9 text-sm md:w-96"
            />
            {isLoading ? (
                <DashboardLoader />
            ) : isError ? (
                <ErrorState title="Couldn&apos;t load the leaderboard." onRetry={() => refetch()} />
            ) : entries.length === 0 ? (
                <EmptyState compact title="Nobody on this leaderboard yet." />
            ) : (
                <ul className="flex max-h-[32rem] flex-col gap-0.5 overflow-y-auto">
                    {entries.map((e) => (
                        <LearnerRow
                            key={`${e.userId ?? e.name}-${e.rank}`}
                            label={e.name}
                            value={score(e)}
                            onOpen={e.userId ? () => onOpenLearner({ userId: e.userId as string, name: e.name }) : undefined}
                        >
                            <span className="flex w-6 shrink-0 justify-center">
                                <RankCell rank={e.rank} />
                            </span>
                            <span className="order-last shrink-0">
                                <BadgeIcons entry={e} />
                            </span>
                        </LearnerRow>
                    ))}
                </ul>
            )}
        </SectionCard>
    );
};

/** LMS → Gamification and Points: points, badges and the leaderboard across the institute. */
export const GamificationOverview = ({ title }: { title: string }) => {
    const brand = useBrandColor();
    const instituteId = getCurrentInstituteId() ?? '';
    const batchOptions = useBatchOptions();
    const batchTerm = getTerminology(ContentTerms.Batch, SystemTerms.Batch);
    const batchesTerm = getTerminologyPlural(ContentTerms.Batch, SystemTerms.Batch);
    const [picked, setPicked] = useState<string[]>([]);
    const [timeline, setTimeline] = useState<TimelineValue>(DEFAULT_TIMELINE);
    const [learner, setLearner] = useState<{ userId: string; name: string } | null>(null);
    const range = resolveTimeline(timeline);
    const sortedPicked = useMemo(() => [...picked].sort(), [picked]);

    const { data: config, isLoading: configLoading } = useQuery({
        queryKey: ['BADGES_REWARDS_CONFIG'],
        queryFn: getBadgesRewardsConfig,
        staleTime: 5 * 60_000,
    });
    const { data, isLoading, isError, refetch } = useQuery({
        ...getGamificationOverviewQuery({
            instituteId,
            packageSessionIds: sortedPicked,
            startDate: range?.start ?? '',
            endDate: range?.end ?? '',
        }),
        enabled: !!instituteId && !!range,
    });

    if (configLoading) return <DashboardLoader />;
    if (config && !config.enabled) {
        return <EmptyState title="Badges and leaderboard are switched off for this institute." />;
    }

    return (
        <div className="flex flex-col gap-5">
            <PageTitle>{title}</PageTitle>
            <div className="flex flex-col gap-3 md:flex-row md:items-end">
                <div className="flex flex-1 flex-col gap-1 text-body font-medium text-neutral-800">
                    {batchTerm}
                    <MultiSelect
                        options={batchOptions}
                        selected={picked}
                        onChange={setPicked}
                        checkboxes
                        placeholder={`All ${batchesTerm.toLowerCase()}`}
                        className="h-auto min-h-9 py-1 text-sm"
                    />
                </div>
                <div className="flex flex-1 flex-col gap-1 text-body font-medium text-neutral-800">
                    Timeline
                    <ReportTimelineFilter value={timeline} onChange={setTimeline} />
                </div>
            </div>

            {!range ? null : isLoading ? (
                <DashboardLoader />
            ) : isError || !data ? (
                <ErrorState title="Couldn&apos;t load points and badges." onRetry={() => refetch()} />
            ) : (
                <>
                    <StatStrip>
                        <Stat label="Points earned" value={data.totalPoints} />
                        <Stat label="Learners earning" value={data.learnersEarning} />
                        <Stat label="Badges earned" value={data.badgesAwarded} />
                        <Stat label="Learners with a badge" value={data.learnersWithBadge} />
                    </StatStrip>
                    <TrendsBlock data={data} brand={brand} />
                    <BadgesBlock data={data} onOpenLearner={setLearner} />
                </>
            )}

            <LeaderboardBlock
                batchOptions={batchOptions}
                batchTerm={batchTerm}
                picked={picked}
                onOpenLearner={setLearner}
            />

            <Dialog open={!!learner} onOpenChange={(open) => !open && setLearner(null)}>
                <DialogContent className="max-h-[85vh] max-w-3xl overflow-y-auto">
                    <DialogHeader>
                        <DialogTitle>{learner?.name}</DialogTitle>
                    </DialogHeader>
                    {learner && (
                        <StudentGamification
                            userId={learner.userId}
                            instituteId={instituteId}
                            packageSessionIds={[]}
                        />
                    )}
                </DialogContent>
            </Dialog>
        </div>
    );
};

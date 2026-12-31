import { useEffect, useMemo, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import type { Icon } from '@phosphor-icons/react';
import {
    ArrowClockwise,
    ChartLineUp,
    ListChecks,
    MagnifyingGlass,
    Megaphone,
    PhoneCall,
    SquaresFour,
    UsersThree,
} from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { PageHeader } from '@/components/design-system/page-header';
import { Segmented } from '@/components/design-system/segmented';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { CRM_DASHBOARD_WIDGET_IDS, type CrmDashboardWidgetId } from '../../-utils/crm-widgets';
import FinanceSummaryWidget from '../FinanceSummaryWidget';
import { useAttentionItems } from './attention-items';
import { useNavSnapshotStore } from '@/lib/capabilities/use-entitlement';
import { PlatformNotices, useDashboardWidgetVisibility } from './BusinessWidgets';
import { AssistantLaunchBar } from '@/components/vacademy-assistant/AssistantLaunchBar';
import { YearReviewDashboardCard } from '@/routes/year-review/-components/YearReviewDashboardCard';
import {
    fetchCrmDashboard,
    isEmptyBlock,
    type CrmBlockId,
    type CrmCallsBlock,
    type CrmCounsellorRow,
    type CrmDashboardBlocks,
    type CrmDashboardResponse,
    type CrmFollowupsBlock,
    type CrmListRow,
    type CrmPipelineBlock,
    type CrmQualityBlock,
    type CrmSourceRow,
    type CrmSummaryBlock,
} from '../../-services/crm-dashboard';
import {
    buildCrmWindow,
    buildInsights,
    CRM_RANGE_OPTIONS,
    pipelineStages,
    type CrmRangeDays,
    type CrmWindow,
} from '../../-utils/crm-dashboard';
import {
    AttentionCard,
    CallsCard,
    CounsellorsCard,
    CrmHero,
    CrmLink,
    FollowupHealthCard,
    InsightsRow,
    KpiRow,
    LeaderboardCard,
    ListsCard,
    PipelineCard,
    QualityCard,
    SourcesCard,
    TodayStrip,
} from './crm-cards';

const NS = 'crmDashboard';
const STALE_MS = 5 * 60 * 1000;

/** Which server blocks each card needs; a hidden card's blocks are never requested. */
const WIDGET_BLOCKS: Record<CrmDashboardWidgetId, CrmBlockId[]> = {
    quickActions: [],
    hero: ['summary'],
    today: ['followups', 'summary'],
    kpis: ['summary', 'followups'],
    insights: ['summary', 'followups', 'sources', 'counsellors'],
    pipeline: ['pipeline'],
    sources: ['sources'],
    followups: ['followups', 'counsellors'],
    attention: ['followups', 'counsellors', 'summary', 'lists'],
    counsellors: ['counsellors'],
    calls: ['calls'],
    lists: ['lists'],
    quality: ['quality'],
    money: [],
};
/** Loaded with the first paint; the rest waits until the lower half scrolls into view. */
const FIRST_PAINT: CrmBlockId[] = ['summary', 'followups', 'pipeline', 'sources', 'counsellors'];

/** A block, or undefined when it was not requested, failed, or the caller can see nothing in it. */
function pick<T>(blocks: CrmDashboardBlocks | undefined, id: CrmBlockId): T | undefined {
    const b = blocks?.[id];
    return b === undefined || isEmptyBlock(b) ? undefined : (b as T);
}

function useInView<T extends Element>(): [React.RefObject<T>, boolean] {
    const ref = useRef<T>(null);
    const [seen, setSeen] = useState(false);
    useEffect(() => {
        if (seen || !ref.current) return;
        const io = new IntersectionObserver(
            (entries) => {
                if (entries.some((e) => e.isIntersecting)) setSeen(true);
            },
            { rootMargin: '300px' }
        );
        io.observe(ref.current);
        return () => io.disconnect();
    }, [seen]);
    return [ref, seen];
}

const statusOf = (error: unknown): number | undefined =>
    (error as { response?: { status?: number } } | null)?.response?.status;
/** Responses that mean "keep the existing dashboard": not CRM staff, or the API is not live yet. */
const UNAVAILABLE = new Set([403, 404]);

function useCrmBlocks(
    window: CrmWindow,
    blocks: CrmBlockId[],
    enabled: boolean,
    refreshCount: number
): {
    data?: CrmDashboardResponse;
    isLoading: boolean;
    isError: boolean;
    unavailable: boolean;
    refetch: () => void;
} {
    const instituteId = getCurrentInstituteId() || '';
    const q = useQuery({
        // Keyed on the calendar days, not the exact minute: coming back to the page within
        // a few minutes reuses the answer. Refresh bumps refreshCount for a new request.
        // eslint-disable-next-line @tanstack/query/exhaustive-deps -- the minute-level window fields are left out on purpose
        queryKey: [
            'crm-dashboard',
            instituteId,
            window.fromDay,
            window.toDay,
            blocks,
            refreshCount,
        ],
        queryFn: () =>
            fetchCrmDashboard({
                institute_id: instituteId,
                from: window.from,
                to: window.to,
                timezone: window.timezone,
                now: window.now,
                today_end: window.todayEnd,
                blocks,
            }),
        enabled: enabled && !!instituteId && blocks.length > 0,
        staleTime: STALE_MS,
        refetchOnWindowFocus: false,
        // A 403 (not institute staff) or 404 (API not deployed yet) will not change on retry.
        retry: (count, error) => !UNAVAILABLE.has(statusOf(error) ?? 0) && count < 1,
    });
    return {
        data: q.data,
        isLoading: q.isLoading && q.fetchStatus !== 'idle',
        isError: q.isError,
        unavailable: UNAVAILABLE.has(statusOf(q.error) ?? 0),
        refetch: q.refetch,
    };
}

function CardSkeleton({ className }: { className?: string }) {
    return <Skeleton className={cn('h-64 rounded-xl', className)} />;
}

function minutesAgo(iso?: string): number | null {
    if (!iso) return null;
    const t = Date.parse(iso);
    return Number.isNaN(t) ? null : Math.max(0, Math.round((Date.now() - t) / 60000));
}

export function CrmDashboard({
    displayName,
    fallback,
}: {
    displayName?: string;
    /** Shown instead when the CRM Dashboard refuses this person (403). */
    fallback?: React.ReactNode;
}) {
    const { t } = useTranslation(NS);
    const [rangeDays, setRangeDays] = useState<CrmRangeDays>(30);
    // Recomputed only when the range changes or Refresh is pressed, so the query key is stable.
    const [stamp, setStamp] = useState(() => Date.now());
    const [refreshCount, setRefreshCount] = useState(0);
    const refresh = () => {
        setStamp(Date.now());
        setRefreshCount((n) => n + 1);
    };
    const window = useMemo(() => buildCrmWindow(rangeDays, new Date(stamp)), [rangeDays, stamp]);

    const visible = CRM_DASHBOARD_WIDGET_IDS;

    const needed = useMemo(() => {
        const s = new Set<CrmBlockId>();
        visible.forEach((id) => WIDGET_BLOCKS[id].forEach((b) => s.add(b)));
        return s;
    }, [visible]);
    const firstBlocks = FIRST_PAINT.filter((b) => needed.has(b));
    const laterBlocks = (['calls', 'lists', 'quality'] as CrmBlockId[]).filter((b) =>
        needed.has(b)
    );

    const [lowerRef, lowerInView] = useInView<HTMLDivElement>();
    const first = useCrmBlocks(window, firstBlocks, true, refreshCount);
    const later = useCrmBlocks(window, laterBlocks, lowerInView, refreshCount);

    const blocks = { ...first.data?.blocks, ...later.data?.blocks };
    const errors = { ...first.data?.errors, ...later.data?.errors };
    const summary = pick<CrmSummaryBlock>(blocks, 'summary');
    const followups = pick<CrmFollowupsBlock>(blocks, 'followups');
    const pipeline = pick<CrmPipelineBlock>(blocks, 'pipeline');
    const sources = pick<CrmSourceRow[]>(blocks, 'sources');
    const counsellors = pick<{ rows: CrmCounsellorRow[] }>(blocks, 'counsellors')?.rows;
    const calls = pick<CrmCallsBlock>(blocks, 'calls');
    const lists = pick<CrmListRow[]>(blocks, 'lists');
    const quality = pick<CrmQualityBlock>(blocks, 'quality');
    const isAdmin = first.data?.admin === true;
    const widgetVisibility = useDashboardWidgetVisibility();
    const nothingVisible = Object.values(blocks).some((b) => isEmptyBlock(b));

    const insights = useMemo(
        () => buildInsights({ summary, followups, sources, counsellors }),
        [summary, followups, sources, counsellors]
    );

    const attention = useAttentionItems({ followups, counsellors, summary, lists, window });

    const updated = minutesAgo(first.data?.generated_at);
    const blockFailed = (id: CrmBlockId) => !!errors[id];

    const rangeControl = (
        <Segmented
            options={CRM_RANGE_OPTIONS.map((d) => ({
                value: d,
                label: t('range.days', { count: d }),
            }))}
            value={rangeDays}
            onChange={setRangeDays}
        />
    );

    // Only shortcuts this person's sidebar offers (unlocked), so none lands on a locked page.
    const navSnapshot = useNavSnapshotStore((s) => s.snapshot);
    const openPaths = useMemo(() => {
        const set = new Set<string>();
        (navSnapshot?.items ?? []).forEach((item) => {
            if (item.locked) return;
            if (item.to) set.add(item.to.split('?')[0]!);
            (item.subItems ?? []).forEach((sub) => {
                if (!sub.locked && sub.subItemLink) set.add(sub.subItemLink.split('?')[0]!);
            });
        });
        return set;
    }, [navSnapshot]);
    const allQuickActions: Array<[string, Icon, string]> = [
        ['recentLeads', UsersThree, '/audience-manager/recent-leads'],
        ['checkLead', MagnifyingGlass, '/audience-manager/lead-lookup'],
        ['followUps', ListChecks, '/audience-manager/follow-ups?bucket=today'],
        ['callLog', PhoneCall, '/audience-manager/call-log'],
        ['leadLists', SquaresFour, '/audience-manager/list'],
        ['reports', ChartLineUp, '/audience-manager/reports'],
        ['announce', Megaphone, '/announcement/create'],
    ];
    const quickActions = navSnapshot
        ? allQuickActions.filter(([, , href]) => openPaths.has(href.split('?')[0]!))
        : allQuickActions;

    const sections: Record<CrmDashboardWidgetId, React.ReactNode> = {
        quickActions: (
            <div className="flex flex-wrap gap-2">
                {quickActions.map(([key, I, href]) => (
                    <CrmLink
                        key={key}
                        href={href}
                        className="inline-flex h-9 items-center gap-2 rounded-lg border border-neutral-200 bg-card px-3 text-body font-medium text-neutral-800 transition-colors hover:border-neutral-300 hover:bg-neutral-50"
                    >
                        <I size={16} className="shrink-0 text-neutral-500" />
                        {t(`quick.${key}`)}
                    </CrmLink>
                ))}
            </div>
        ),
        hero: summary ? (
            <CrmHero
                summary={summary}
                window={window}
                rangeDays={rangeDays}
                rangeControl={rangeControl}
                actions={null}
                footer={<KpiRow summary={summary} followups={followups} window={window} joined />}
            />
        ) : first.isLoading ? (
            <CardSkeleton className="h-52" />
        ) : null,
        today: <TodayStrip followups={followups} summary={summary} calls={calls} window={window} />,
        // The period's results are the foot of the hero card. On their own only when there is no hero.
        kpis: summary ? null : <KpiRow followups={followups} window={window} />,
        // Problems are listed under "Needs attention"; the strip is for what is going well.
        insights: (
            <InsightsRow
                insights={insights.filter((x) => x.tone !== 'danger' && x.tone !== 'warning')}
            />
        ),
        pipeline: pipeline ? (
            <PipelineCard
                stages={pipelineStages(pipeline, t('pipeline.noStatus'))}
                window={window}
            />
        ) : blockFailed('pipeline') ? null : first.isLoading ? (
            <CardSkeleton />
        ) : null,
        sources: sources ? (
            <SourcesCard rows={sources} />
        ) : first.isLoading ? (
            <CardSkeleton />
        ) : null,
        followups: counsellors ? (
            <FollowupHealthCard counsellors={counsellors} />
        ) : first.isLoading ? (
            <CardSkeleton />
        ) : null,
        attention: first.data ? (
            <AttentionCard items={attention} />
        ) : first.isLoading ? (
            <CardSkeleton />
        ) : null,
        counsellors: counsellors ? (
            <div className="grid gap-4 xl:grid-cols-3">
                <div className="min-w-0 xl:col-span-2">
                    <CounsellorsCard rows={counsellors} />
                </div>
                <LeaderboardCard rows={counsellors} />
            </div>
        ) : first.isLoading ? (
            <CardSkeleton />
        ) : null,
        calls: calls ? <CallsCard calls={calls} /> : later.isLoading ? <CardSkeleton /> : null,
        lists: lists ? <ListsCard rows={lists} /> : later.isLoading ? <CardSkeleton /> : null,
        quality: quality ? (
            <QualityCard block={quality} />
        ) : later.isLoading ? (
            <CardSkeleton />
        ) : null,
        money:
            isAdmin && widgetVisibility.visible('financeSummary') ? (
                <FinanceSummaryWidget instituteId={getCurrentInstituteId() || ''} />
            ) : null,
    };

    // Cards that sit side by side: two independent columns, what waits for someone first. The
    // last card of each column fills up what is left, so both columns end on one line.
    const COLUMNS: { left: CrmDashboardWidgetId[]; right: CrmDashboardWidgetId[] } = {
        left: ['attention', 'pipeline'],
        right: ['sources', 'followups'],
    };
    const PAIRS: Array<[CrmDashboardWidgetId, CrmDashboardWidgetId]> = [['calls', 'quality']];
    const rendered = new Set<CrmDashboardWidgetId>();
    const lowerStart = visible.findIndex(
        (id) => id === 'calls' || id === 'lists' || id === 'quality'
    );

    // Not institute staff for the CRM (e.g. a counsellor who also holds the learner
    // role), or the dashboard API is not deployed yet: keep their existing dashboard
    // instead of an error card.
    if (first.unavailable && fallback) return <>{fallback}</>;

    return (
        <div className="flex flex-col gap-5">
            <PageHeader
                title={
                    displayName ? t('header.greeting', { name: displayName }) : t('header.title')
                }
                description={isAdmin ? t('header.subtitleAdmin') : t('header.subtitleScoped')}
                actions={
                    <>
                        {updated !== null && (
                            <span className="text-caption text-neutral-500">
                                {t('header.updated', { count: updated })}
                            </span>
                        )}
                        <MyButton buttonType="secondary" scale="medium" onClick={refresh}>
                            <ArrowClockwise size={16} />
                            {t('common.refresh')}
                        </MyButton>
                    </>
                }
            />

            {widgetVisibility.visible('assistantLaunchBar') && <AssistantLaunchBar flush />}

            <PlatformNotices />

            {/* The institute's year in review. Renders nothing for an institute without one. */}
            {isAdmin && <YearReviewDashboardCard />}

            {first.isError && (
                <ErrorState message={t('common.loadFailed')} onRetry={() => first.refetch()} />
            )}
            {nothingVisible && <EmptyState title={t('common.noAccess')} />}

            {visible.map((id, i) => {
                if (rendered.has(id)) return null;
                rendered.add(id);
                if ([...COLUMNS.left, ...COLUMNS.right].includes(id)) {
                    [...COLUMNS.left, ...COLUMNS.right].forEach((c) => rendered.add(c));
                    const column = (ids: CrmDashboardWidgetId[]) =>
                        ids.map((c) => (
                            <div
                                key={c}
                                className="flex min-w-0 flex-col last:grow empty:hidden [&>*]:grow"
                            >
                                {sections[c]}
                            </div>
                        ));
                    return (
                        <div key={id} className="grid gap-4 xl:grid-cols-2">
                            <div className="flex min-w-0 flex-col gap-4">
                                {column(COLUMNS.left)}
                            </div>
                            <div className="flex min-w-0 flex-col gap-4">
                                {column(COLUMNS.right)}
                            </div>
                        </div>
                    );
                }
                const pair = PAIRS.find(([a, b]) => a === id || b === id);
                const partner = pair ? (pair[0] === id ? pair[1] : pair[0]) : null;
                const marker = i === lowerStart ? <div ref={lowerRef} /> : null;
                if (partner && !rendered.has(partner)) {
                    rendered.add(partner);
                    return (
                        <div key={id}>
                            {marker}
                            <div className="grid gap-4 xl:grid-cols-2">
                                <div className="min-w-0 empty:hidden">{sections[id]}</div>
                                <div className="min-w-0 empty:hidden">{sections[partner]}</div>
                            </div>
                        </div>
                    );
                }
                return (
                    <div key={id} className="min-w-0 empty:hidden">
                        {marker}
                        {sections[id]}
                    </div>
                );
            })}
            {lowerStart < 0 && <div ref={lowerRef} />}
        </div>
    );
}

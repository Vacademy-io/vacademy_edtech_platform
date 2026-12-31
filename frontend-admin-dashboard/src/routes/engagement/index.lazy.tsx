import { createLazyFileRoute, getRouteApi, useNavigate } from '@tanstack/react-router';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { ArrowClockwise, GearSix, Plus, WarningCircle } from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Skeleton } from '@/components/ui/skeleton';
import { Tabs, TabsContent } from '@/components/ui/tabs';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { MyButton } from '@/components/design-system/button';
import { MyPagination } from '@/components/design-system/pagination';
import { listPlans } from './-services/engagement-service';
import { isUserAdmin, isUserTeacher } from '@/utils/userDetails';
import type { EngagementPlanRequest, PlanListSort } from './-types/types';
import { AiPlanWizard } from '@/routes/engagement/-components/AiPlanWizard';
import { PlanComposerDialog } from './-components/PlanComposerDialog';
import { PlanCard, lookAlikePlanIds } from './-components/PlanCard';
import {
    DEFAULT_LIFECYCLE_FILTER,
    PlanListToolbar,
    isLifecycleFilter,
    lifecycleStatuses,
    type LifecycleFilter,
} from './-components/list/PlanListToolbar';
import { PageHeader } from '@/components/design-system/page-header';
import { EmptyState as EmptyStateBase } from '@/components/design-system/empty-state';

const routeApi = getRouteApi('/engagement/');

export const Route = createLazyFileRoute('/engagement/')({
    component: EngagementPlans,
});

const PAGE_SIZE = 20;
const SEARCH_DEBOUNCE_MS = 300;

/** What the page-level composer opens with: a new plan, an existing one, or a draft. */
interface ComposerTarget {
    /** Bumped on every open so the composer mounts fresh (nothing carried over). */
    key: number;
    planId?: string | null;
    draft?: EngagementPlanRequest | null;
}

/** Daily engagement plans: what learners are shown, and when, for every batch. */
function EngagementPlans() {
    const { t } = useTranslation('engagement');
    const navigate = useNavigate();
    const { packageSessionId } = routeApi.useSearch();
    const { setNavHeading } = useNavHeadingStore();

    const [composerOpen, setComposerOpen] = useState(false);
    const [composer, setComposer] = useState<ComposerTarget>({ key: 0 });
    const openComposer = useCallback((target: Omit<ComposerTarget, 'key'> = {}) => {
        setComposer((prev) => ({ key: prev.key + 1, ...target }));
        setComposerOpen(true);
    }, []);
    const [aiOpen, setAiOpen] = useState(false);

    const [lifecycle, setLifecycle] = useState<LifecycleFilter>(DEFAULT_LIFECYCLE_FILTER);
    const [search, setSearch] = useState('');
    const [q, setQ] = useState('');
    const [sort, setSort] = useState<PlanListSort>('CREATED');
    // Teachers land on their own batches; admins see the whole institute. Either can flip it.
    const [mine, setMine] = useState(() => !isUserAdmin() && isUserTeacher());
    // The page belongs to one set of filters: any filter change starts again at page 1,
    // without first fetching the old page number under the new filters.
    const filterKey = JSON.stringify([packageSessionId ?? '', lifecycle, q, sort, mine]);
    const [paging, setPaging] = useState({ filterKey, page: 0 });
    const page = paging.filterKey === filterKey ? paging.page : 0;
    const setPage = useCallback(
        (next: number) => setPaging({ filterKey, page: Math.max(0, next) }),
        [filterKey]
    );

    useEffect(() => {
        setNavHeading(t('page.title'));
    }, [setNavHeading, t]);

    useEffect(() => {
        const timer = window.setTimeout(() => setQ(search.trim()), SEARCH_DEBOUNCE_MS);
        return () => window.clearTimeout(timer);
    }, [search]);

    const { data, isLoading, isError, isFetching, isPlaceholderData, refetch } = useQuery({
        queryKey: ['engagement-plans', { packageSessionId, lifecycle, q, sort, page, mine }],
        queryFn: () =>
            listPlans({
                packageSessionId,
                status: lifecycleStatuses(lifecycle),
                q: q || undefined,
                sort,
                page,
                size: PAGE_SIZE,
                mine,
            }),
        placeholderData: keepPreviousData,
    });

    const plans = useMemo(() => data?.plans ?? [], [data]);
    const lookAlikes = useMemo(() => lookAlikePlanIds(plans), [plans]);
    // The batch chip's name comes from the plans; remember it so a filter that empties
    // the list does not turn it into "This batch".
    const [knownBatch, setKnownBatch] = useState<{ id: string; label: string } | null>(null);
    const listedBatchLabel = packageSessionId
        ? plans.find((plan) => plan.packageSessionId === packageSessionId)?.packageSessionLabel
        : undefined;
    useEffect(() => {
        if (packageSessionId && listedBatchLabel) {
            setKnownBatch({ id: packageSessionId, label: listedBatchLabel });
        }
    }, [packageSessionId, listedBatchLabel]);
    const batchName =
        listedBatchLabel ??
        (knownBatch && knownBatch.id === packageSessionId ? knownBatch.label : undefined);
    const totalPages = Math.max(1, data?.totalPages ?? 1);

    // Removing the last plan on the last page would leave an empty page behind.
    useEffect(() => {
        if (data && !isPlaceholderData && page > 0 && page >= totalPages) setPage(totalPages - 1);
    }, [data, isPlaceholderData, page, totalPages, setPage]);
    const totalRows = data?.totalRows ?? plans.length;
    const filtered = lifecycle !== DEFAULT_LIFECYCLE_FILTER || Boolean(q) || mine;
    const reload = () => void refetch();

    const setBatch = (next: string | undefined) =>
        void navigate({
            to: '/engagement',
            search: { packageSessionId: next },
        });

    const clearFilters = () => {
        setLifecycle(DEFAULT_LIFECYCLE_FILTER);
        setSearch('');
        setMine(false);
        setQ('');
    };

    return (
        <LayoutContainer>
            <div className="space-y-6">
                <PageHeader
                    title={t('page.title')}
                    description={t('page.subtitle')}
                    actions={
                        <>
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                className="w-9 px-0 sm:w-auto sm:min-w-0 sm:px-3"
                                aria-label={t('page.settings')}
                                onClick={() =>
                                    void navigate({
                                        to: '/settings',
                                        search: { selectedTab: 'engagement' },
                                    })
                                }
                            >
                                <GearSix size={16} aria-hidden />
                                <span className="hidden sm:inline">{t('page.settings')}</span>
                            </MyButton>
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                className="sm:min-w-0"
                                onClick={() => setAiOpen(true)}
                            >
                                <AiMark size={16} aria-hidden /> {t('page.planWithAi')}
                            </MyButton>
                            <MyButton
                                type="button"
                                className="sm:min-w-0"
                                onClick={() => openComposer()}
                            >
                                <Plus size={16} aria-hidden /> {t('page.newPlan')}
                            </MyButton>
                        </>
                    }
                />

                <Tabs
                    value={lifecycle}
                    onValueChange={(value) => {
                        if (isLifecycleFilter(value)) setLifecycle(value);
                    }}
                    className="space-y-4"
                >
                    <PlanListToolbar
                        packageSessionId={packageSessionId}
                        batchName={batchName}
                        onBatchChange={setBatch}
                        search={search}
                        onSearchChange={setSearch}
                        sort={sort}
                        onSortChange={setSort}
                        mine={mine}
                        onMineChange={setMine}
                    />

                    <TabsContent value={lifecycle} className="mt-0 space-y-4 focus-visible:ring-0">
                        <h2 className="sr-only">{t('list.heading')}</h2>

                        {isLoading && (
                            <div className="space-y-3" aria-busy>
                                {[0, 1, 2].map((n) => (
                                    <Skeleton key={n} className="h-24 w-full rounded-lg" />
                                ))}
                            </div>
                        )}

                        {/* Before the empty state: a failed load must not read as "no plans". */}
                        {isError && !isLoading && (
                            <Alert className="border-danger-200 bg-danger-50 text-danger-700">
                                <div className="flex flex-wrap items-center gap-3">
                                    <WarningCircle size={18} className="shrink-0" aria-hidden />
                                    <AlertDescription className="min-w-0 flex-1">
                                        {t('page.loadError')}
                                    </AlertDescription>
                                    <MyButton
                                        type="button"
                                        buttonType="secondary"
                                        scale="small"
                                        onClick={reload}
                                    >
                                        <ArrowClockwise size={14} aria-hidden /> {t('common.retry')}
                                    </MyButton>
                                </div>
                            </Alert>
                        )}

                        {!isLoading && !isError && plans.length === 0 && (
                            <EmptyState
                                filtered={filtered}
                                forBatch={Boolean(packageSessionId)}
                                onClear={clearFilters}
                                onNew={() => openComposer()}
                                onAi={() => setAiOpen(true)}
                            />
                        )}

                        {!isError && plans.length > 0 && (
                            <>
                                <p className="text-caption text-neutral-600" aria-live="polite">
                                    {t('list.count', { count: totalRows })}
                                </p>
                                <ul
                                    className={
                                        isFetching && isPlaceholderData
                                            ? 'space-y-3 opacity-60 transition-opacity'
                                            : 'space-y-3 transition-opacity'
                                    }
                                    aria-busy={isFetching || undefined}
                                >
                                    {plans.map((plan) => (
                                        <li key={plan.id}>
                                            <PlanCard
                                                plan={plan}
                                                hideBatch={Boolean(packageSessionId)}
                                                showCreated={lookAlikes.has(plan.id)}
                                                onChanged={reload}
                                                onOpenPlan={(planId) => openComposer({ planId })}
                                            />
                                        </li>
                                    ))}
                                </ul>
                                {totalPages > 1 && (
                                    <MyPagination
                                        currentPage={page}
                                        totalPages={totalPages}
                                        onPageChange={setPage}
                                    />
                                )}
                            </>
                        )}
                    </TabsContent>
                </Tabs>
            </div>

            <AiPlanWizard
                open={aiOpen}
                onOpenChange={setAiOpen}
                onCreated={reload}
                defaultPackageSessionId={packageSessionId}
            />

            <PlanComposerDialog
                key={composer.key}
                open={composerOpen}
                onOpenChange={setComposerOpen}
                onCreated={reload}
                defaultPackageSessionId={packageSessionId}
                planId={composer.planId ?? null}
                draft={composer.draft ?? null}
            />
        </LayoutContainer>
    );
}

function EmptyState({
    filtered,
    forBatch,
    onClear,
    onNew,
    onAi,
}: {
    filtered: boolean;
    forBatch: boolean;
    onClear: () => void;
    onNew: () => void;
    onAi: () => void;
}) {
    const { t } = useTranslation('engagement');
    if (filtered) {
        return (
            <EmptyStateBase
                title={t('list.emptyFiltered')}
                description={t('list.emptyFilteredHint')}
                action={
                    <MyButton type="button" buttonType="secondary" onClick={onClear}>
                        {t('list.clearFilters')}
                    </MyButton>
                }
            />
        );
    }
    return (
        <EmptyStateBase
            title={forBatch ? t('list.emptyBatch') : t('page.noPlans')}
            description={t('list.emptyHint')}
            action={
                <>
                    <MyButton type="button" buttonType="secondary" onClick={onAi}>
                        <AiMark size={16} aria-hidden /> {t('page.planWithAi')}
                    </MyButton>
                    <MyButton buttonType="secondary" type="button" onClick={onNew}>
                        <Plus size={16} aria-hidden /> {t('page.newPlan')}
                    </MyButton>
                </>
            }
        />
    );
}

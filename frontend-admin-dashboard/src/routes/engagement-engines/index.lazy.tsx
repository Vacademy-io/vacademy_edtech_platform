import { createLazyFileRoute, Link, useNavigate } from '@tanstack/react-router';
import { EnginesStatusCounts } from './-components/EnginesStatusCounts';
import { EngagementTasksStrip } from '@/components/shared/crm-enhance/group-summary-strips';
import { Helmet } from 'react-helmet';
import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { ColumnDef } from '@tanstack/react-table';
import { ListBullets, Plus, SquaresFour, Tray } from '@phosphor-icons/react';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { MyButton } from '@/components/design-system/button';
import { MyTable } from '@/components/design-system/table';
import { Skeleton } from '@/components/ui/skeleton';
import { Switch } from '@/components/ui/switch';
import {
    staticTableData,
    useIsInstituteAdmin,
} from '@/components/shared/crm-enhance/group-dashboard-shell';
import { useGroupDashboard, type EngagementSections } from '@/services/group-dashboard';
import { getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { RoleTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { cn } from '@/lib/utils';
import { useEngines } from './-hooks';
import { ToneBadge } from './-components/ToneBadge';
import {
    buildChannelMeta,
    buildEngineStatusMeta,
    buildLanguageOptions,
    CHANNEL_ORDER,
} from './-constants';
import { cadenceText, enabledChannels, formatDateTime } from './-utils';
import type { ChannelKey, EngagementEngine, EngineStatus } from './-types';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { PageHeader } from '@/components/design-system/page-header';
import { SearchField } from '@/components/design-system/search-field';
import { FilterSelect } from '@/components/design-system/filter-select';
import { Segmented } from '@/components/design-system/segmented';

export const Route = createLazyFileRoute('/engagement-engines/')({
    component: EngagementEnginesPage,
});

type EngineStats = EngagementSections['engines'][number];
type ViewMode = 'cards' | 'table';

const fmt = (n: number) => n.toLocaleString('en-IN');

/** A one-line next step for engines that are not sending yet. */
const STATUS_HINT: Partial<Record<EngineStatus, string>> = {
    TEMPLATES_PENDING: 'card.hint.templatesPending',
    DRY_RUN: 'card.hint.dryRun',
    DRAFT: 'card.hint.draft',
};

function EngineCard({ engine, stats }: { engine: EngagementEngine; stats?: EngineStats }) {
    const { t } = useTranslation('engagementEnginesIndex');
    const { t: tConstants } = useTranslation('engagementEnginesConstants');
    const meta = buildEngineStatusMeta(tConstants)[engine.status] ?? {
        label: engine.status,
        tone: 'neutral' as const,
    };
    const channelMeta = buildChannelMeta(tConstants);
    const channels = enabledChannels(engine);
    const language =
        buildLanguageOptions(tConstants).find((l) => l.value === engine.language)?.label ??
        engine.language;
    const hint = STATUS_HINT[engine.status];
    const setup = [
        channels.length
            ? channels.map((c) => channelMeta[c].label).join(', ')
            : t('card.noChannels'),
        cadenceText(engine.cadenceHours, tConstants),
        language,
    ].join(' · ');
    return (
        <article className="relative flex flex-col gap-3 rounded-xl border border-neutral-200 bg-card p-4 transition-colors hover:border-neutral-300 hover:bg-neutral-50 md:px-5">
            <div>
                <div className="flex items-start justify-between gap-3">
                    <h2 className="min-w-0 text-title text-neutral-900">
                        <Link
                            to="/engagement-engines/$engineId"
                            params={{ engineId: engine.id }}
                            className="line-clamp-2 after:absolute after:inset-0 after:rounded-xl focus-visible:outline-none focus-visible:after:ring-2 focus-visible:after:ring-ring"
                        >
                            {engine.name}
                        </Link>
                    </h2>
                    <ToneBadge label={meta.label} tone={meta.tone} className="shrink-0" />
                </div>
                {engine.objective && (
                    <p className="mt-0.5 line-clamp-2 text-body text-neutral-600">
                        {engine.objective}
                    </p>
                )}
                <p className="mt-2 text-caption text-neutral-600">{setup}</p>
            </div>
            {stats && (
                <dl className="grid grid-cols-4 gap-2 border-t border-neutral-100 pt-3">
                    {(['members', 'drafted', 'completed', 'failed'] as const).map((key) => (
                        <div key={key} className="flex min-w-0 flex-col-reverse">
                            <dt className="truncate text-caption text-neutral-600">
                                {t(`card.stats.${key}`)}
                            </dt>
                            <dd
                                className={cn(
                                    'text-subtitle font-semibold tabular-nums text-neutral-900',
                                    key === 'failed' && stats.failed > 0 && 'text-danger-600'
                                )}
                            >
                                {fmt(stats[key])}
                            </dd>
                        </div>
                    ))}
                </dl>
            )}
            {(hint || engine.lastSweptAt) && (
                <div className="mt-auto flex flex-wrap items-center justify-between gap-x-3 gap-y-1 text-caption text-neutral-600">
                    {hint && <span>{t(hint)}</span>}
                    {engine.lastSweptAt && (
                        <span>
                            {t('card.lastRun', { when: formatDateTime(engine.lastSweptAt) })}
                        </span>
                    )}
                </div>
            )}
        </article>
    );
}

function EngagementEnginesPage() {
    const navigate = useNavigate();
    const { setNavHeading } = useNavHeadingStore();
    const { data: engines, isLoading, isError, refetch } = useEngines();
    const { t } = useTranslation('engagementEnginesIndex');
    const { t: tConstants } = useTranslation('engagementEnginesConstants');

    // Same query (and cache entry) the tasks strip below already loads, so the per-engine
    // numbers on the cards cost no extra request. Admins only, like that strip.
    const isAdmin = useIsInstituteAdmin();
    const dash = useGroupDashboard<EngagementSections>('engagement', 30, isAdmin);
    const statsById = useMemo(() => {
        const m: Record<string, EngineStats> = {};
        (dash.data?.sections.engines ?? []).forEach((e) => (m[e.engine_id] = e));
        return m;
    }, [dash.data]);

    const [statusView, setStatusView] = useState('all');
    const [search, setSearch] = useState('');
    const [channel, setChannel] = useState('');
    const [language, setLanguage] = useState('');
    const [showArchived, setShowArchived] = useState(false);
    const [view, setView] = useState<ViewMode>('cards');

    useEffect(() => {
        setNavHeading(t('title'));
    }, [setNavHeading, t]);

    const all = engines ?? [];
    const q = search.trim().toLowerCase();
    const rows = all.filter(
        (e) =>
            (statusView === 'all'
                ? showArchived || e.status !== 'ARCHIVED'
                : e.status === statusView) &&
            (!q ||
                e.name.toLowerCase().includes(q) ||
                (e.objective ?? '').toLowerCase().includes(q)) &&
            (!channel || enabledChannels(e).includes(channel as ChannelKey)) &&
            (!language || e.language === language)
    );
    const filtersOn = statusView !== 'all' || !!q || !!channel || !!language || showArchived;
    const clearFilters = () => {
        setStatusView('all');
        setSearch('');
        setChannel('');
        setLanguage('');
        setShowArchived(false);
    };

    const channelMeta = buildChannelMeta(tConstants);
    const languageOptions = buildLanguageOptions(tConstants);
    const statusMeta = buildEngineStatusMeta(tConstants);
    const emptyDescription = t('empty.description', {
        term: getTerminologyPlural(RoleTerms.Learner, SystemTerms.Learner).toLowerCase(),
    });

    // Built every render (labels come from t), not memoised.
    const columns: ColumnDef<EngagementEngine>[] = [
        {
            id: 'name',
            header: t('table.engine'),
            size: 280,
            cell: ({ row }) => (
                <div className="min-w-0">
                    <Link
                        to="/engagement-engines/$engineId"
                        params={{ engineId: row.original.id }}
                        className="block truncate text-body font-medium text-neutral-900 hover:text-primary-600"
                    >
                        {row.original.name}
                    </Link>
                    {row.original.objective && (
                        <p className="truncate text-caption text-neutral-600">
                            {row.original.objective}
                        </p>
                    )}
                </div>
            ),
        },
        {
            id: 'status',
            header: t('table.status'),
            size: 140,
            cell: ({ row }) => {
                const m = statusMeta[row.original.status] ?? {
                    label: row.original.status,
                    tone: 'neutral' as const,
                };
                return <ToneBadge label={m.label} tone={m.tone} />;
            },
        },
        {
            id: 'channels',
            header: t('table.channels'),
            size: 200,
            cell: ({ row }) => (
                <span className="text-body">
                    {enabledChannels(row.original)
                        .map((c) => channelMeta[c].label)
                        .join(', ') || '—'}
                </span>
            ),
        },
        {
            id: 'language',
            header: t('table.language'),
            size: 110,
            cell: ({ row }) => (
                <span className="text-caption">
                    {languageOptions.find((l) => l.value === row.original.language)?.label ??
                        row.original.language}
                </span>
            ),
        },
        {
            id: 'cadence',
            header: t('table.cadence'),
            size: 100,
            cell: ({ row }) => (
                <span className="text-caption">
                    {cadenceText(row.original.cadenceHours, tConstants)}
                </span>
            ),
        },
        ...(isAdmin && dash.data
            ? (['members', 'drafted', 'completed'] as const).map(
                  (k): ColumnDef<EngagementEngine> => ({
                      id: k,
                      header: t(`table.${k}`),
                      size: 100,
                      cell: ({ row }) => (
                          <span className="tabular-nums">
                              <span className="text-caption">
                                  {statsById[row.original.id]
                                      ? fmt(statsById[row.original.id]![k])
                                      : '—'}
                              </span>
                          </span>
                      ),
                  })
              )
            : []),
        {
            id: 'lastRun',
            header: t('table.lastRun'),
            size: 140,
            cell: ({ row }) => (
                <span className="text-caption">
                    {row.original.lastSweptAt ? formatDateTime(row.original.lastSweptAt) : '—'}
                </span>
            ),
        },
    ];

    return (
        <LayoutContainer>
            <Helmet>
                <title>{t('title')}</title>
            </Helmet>
            <div className="flex flex-col gap-5">
                <PageHeader
                    title={t('title')}
                    description={t('subtitle')}
                    actions={
                        <>
                            <MyButton
                                buttonType="secondary"
                                scale="medium"
                                onClick={() => navigate({ to: '/engagement-engines/inbox' })}
                            >
                                <Tray className="size-4" /> {t('actions.taskInbox')}
                            </MyButton>
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                onClick={() => navigate({ to: '/engagement-engines/create' })}
                            >
                                <Plus className="size-4" /> {t('actions.newEngine')}
                            </MyButton>
                        </>
                    }
                />

                <EngagementTasksStrip />
                {!isLoading && !isError && (
                    <EnginesStatusCounts
                        statuses={all.map((e) => e.status)}
                        active={statusView}
                        onSelect={setStatusView}
                        includeArchived={showArchived}
                    />
                )}

                {!isLoading && !isError && all.length > 0 && (
                    <div className="flex flex-wrap items-center gap-2">
                        <SearchField
                            value={search}
                            onChange={(e) => setSearch(e.target.value)}
                            placeholder={t('toolbar.search')}
                            aria-label={t('toolbar.search')}
                        />
                        <FilterSelect
                            label={t('toolbar.allChannels')}
                            value={channel}
                            onChange={setChannel}
                            options={CHANNEL_ORDER.map((c) => ({
                                value: c,
                                label: channelMeta[c].label,
                            }))}
                        />
                        <FilterSelect
                            label={t('toolbar.anyLanguage')}
                            value={language}
                            onChange={setLanguage}
                            options={languageOptions}
                        />
                        <label className="flex items-center gap-2 text-neutral-700">
                            <Switch checked={showArchived} onCheckedChange={setShowArchived} />
                            <span className="text-body">{t('toolbar.showArchived')}</span>
                        </label>
                        <Segmented
                            className="ms-auto"
                            value={view}
                            onChange={setView}
                            options={[
                                { value: 'cards', icon: SquaresFour, label: t('toolbar.cards') },
                                { value: 'table', icon: ListBullets, label: t('toolbar.table') },
                            ]}
                        />
                    </div>
                )}

                {isLoading && (
                    <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
                        {[0, 1, 2].map((i) => (
                            <Skeleton key={i} className="h-44 w-full rounded-xl" />
                        ))}
                    </div>
                )}

                {isError && <ErrorState title={t('error')} onRetry={() => refetch()} />}

                {!isLoading && !isError && all.length === 0 && (
                    <EmptyState title={t('empty.title')} description={emptyDescription} />
                )}

                {!isLoading && !isError && all.length > 0 && rows.length === 0 && (
                    <EmptyState
                        title={t('filteredEmpty.title')}
                        action={
                            filtersOn && (
                                <MyButton
                                    buttonType="secondary"
                                    scale="small"
                                    onClick={clearFilters}
                                >
                                    {t('filteredEmpty.clear')}
                                </MyButton>
                            )
                        }
                    />
                )}

                {!isLoading && !isError && rows.length > 0 && view === 'cards' && (
                    <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
                        {rows.map((e) => (
                            <EngineCard key={e.id} engine={e} stats={statsById[e.id]} />
                        ))}
                    </div>
                )}

                {!isLoading && !isError && rows.length > 0 && view === 'table' && (
                    <MyTable<EngagementEngine>
                        data={staticTableData(rows)}
                        columns={columns}
                        isLoading={false}
                        error={null}
                        currentPage={0}
                        enableColumnResizing={false}
                        enableColumnPinning={false}
                        scrollable
                    />
                )}
            </div>
        </LayoutContainer>
    );
}

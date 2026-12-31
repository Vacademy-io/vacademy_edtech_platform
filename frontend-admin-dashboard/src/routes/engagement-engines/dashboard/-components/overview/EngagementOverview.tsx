import { useMemo, useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import type { ColumnDef } from '@tanstack/react-table';
import { HourglassMedium, Lightning, Tray } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { SectionCard } from '@/components/design-system/section-card';
import { StatusPill } from '@/components/design-system/status-chips';
import { codeToWords } from '@/lib/formatters';
import { AiMark } from '@/components/design-system/ai-mark';
import { MyTable } from '@/components/design-system/table';
import { InsightStrip, StatStrip, type Insight } from '@/components/shared/crm-enhance';
import { GroupHero } from '@/components/shared/crm-enhance/group-hero';
import {
    GroupDashboardShell,
    staticTableData,
    useIsInstituteAdmin,
} from '@/components/shared/crm-enhance/group-dashboard-shell';
import { CrmLink } from '@/routes/dashboard/-components/crm/crm-cards';
import { formatNumber, formatPercent, pctChange } from '@/routes/dashboard/-utils/crm-dashboard';
import {
    useGroupDashboard,
    type EngagementSections,
    type GroupRangeDays,
} from '@/services/group-dashboard';
import { cn } from '@/lib/utils';
import { buildEngineStatusMeta } from '@/routes/engagement-engines/-constants';
import { ActionCenterPanel } from '../action-center/ActionCenter';
import type { EngineStatus } from '@/routes/engagement-engines/-types';
import { EmptyState } from '@/components/design-system/empty-state';

type EngineRow = EngagementSections['engines'][number];

/**
 * Engagement Dashboard "Overview" tab: what the AI engagement engines drafted and sent, and
 * what is waiting on the team, over 7/30/90 days. Whole-institute numbers, so admins only.
 * The "Daily report" tab is the other view; both carry the switch in the page header.
 */
export function EngagementOverview({ viewSwitch }: { viewSwitch: ReactNode }) {
    const { t } = useTranslation('crmPages');
    const { t: tConstants } = useTranslation('engagementEnginesConstants');
    const isAdmin = useIsInstituteAdmin();
    const [days, setDays] = useState<GroupRangeDays>(30);
    const q = useGroupDashboard<EngagementSections>('engagement', days, isAdmin);
    const tot = q.data?.sections.totals;
    const daily = q.data?.sections.daily ?? [];
    const engines = useMemo(() => q.data?.sections.engines ?? [], [q.data]);
    const active = engines.filter((e) => e.status === 'ACTIVE').length;
    const members = engines.reduce((a, e) => a + e.members, 0);
    const holdout = engines.reduce((a, e) => a + e.holdout, 0);

    const insights: Insight[] = [];
    if (tot) {
        if (tot.open_over_day > 0) {
            insights.push({
                key: 'waiting',
                tone: 'danger',
                title: t('engageDash.insights.waiting.title', {
                    total: formatNumber(tot.open_over_day),
                }),
                text: t('engageDash.insights.waiting.text'),
                href: '/engagement-engines/inbox',
            });
        }
        const stuck = engines.filter((e) => e.status === 'TEMPLATES_PENDING');
        if (stuck[0]) {
            insights.push({
                key: 'templates',
                tone: 'warning',
                title: t('engageDash.insights.templates.title', { name: stuck[0].name }),
                text: t('engageDash.insights.templates.text', {
                    total: formatNumber(stuck[0].members),
                }),
                href: `/engagement-engines/${stuck[0].engine_id}`,
            });
        }
        if (tot.failed > 0) {
            insights.push({
                key: 'failed',
                tone: 'warning',
                title: t('engageDash.insights.failed.title', { total: formatNumber(tot.failed) }),
                text: t('engageDash.insights.failed.text'),
                href: '/engagement-engines/inbox?filter=failed',
            });
        }
        if (tot.drafted > 0) {
            insights.push({
                key: 'completion',
                tone: 'success',
                title: t('engageDash.insights.completion.title', {
                    rate: formatPercent(tot.completed, tot.drafted, 0),
                }),
                text: t('engageDash.insights.completion.text', {
                    expired: formatNumber(tot.expired),
                }),
            });
        }
    }

    const columns = useMemo<ColumnDef<EngineRow>[]>(
        () => [
            {
                id: 'name',
                header: t('engageDash.engines.col.engine'),
                size: 240,
                cell: ({ row }) => {
                    const status =
                        buildEngineStatusMeta(tConstants)[row.original.status as EngineStatus];
                    return (
                        <CrmLink
                            href={`/engagement-engines/${row.original.engine_id}`}
                            className="group flex min-w-0 items-center gap-2"
                        >
                            <span className="truncate font-medium text-neutral-900 group-hover:text-primary-600">
                                {row.original.name}
                            </span>
                            <StatusPill tone={status?.tone ?? 'neutral'} className="shrink-0">
                                {status?.label ?? codeToWords(row.original.status)}
                            </StatusPill>
                        </CrmLink>
                    );
                },
            },
            {
                id: 'members',
                header: t('engageDash.engines.col.members'),
                size: 110,
                cell: ({ row }) => (
                    <span className="tabular-nums text-neutral-900">
                        {formatNumber(row.original.members)}
                        {row.original.holdout > 0 &&
                            ` · ${t('engageDash.engines.holdout', {
                                total: formatNumber(row.original.holdout),
                            })}`}
                    </span>
                ),
            },
            {
                id: 'drafted',
                header: t('engageDash.engines.col.drafted'),
                size: 90,
                cell: ({ row }) => (
                    <span className="tabular-nums text-neutral-900">
                        {formatNumber(row.original.drafted)}
                    </span>
                ),
            },
            {
                id: 'completed',
                header: t('engageDash.engines.col.completed'),
                size: 110,
                cell: ({ row }) => (
                    <span className="tabular-nums text-neutral-900">
                        {formatNumber(row.original.completed)}
                        {row.original.drafted > 0 &&
                            ` · ${formatPercent(row.original.completed, row.original.drafted, 0)}`}
                    </span>
                ),
            },
            {
                id: 'failed',
                header: t('engageDash.engines.col.failed'),
                size: 80,
                cell: ({ row }) => (
                    <span
                        className={cn(
                            'tabular-nums',
                            row.original.failed > 0
                                ? 'font-medium text-danger-600'
                                : 'text-neutral-500'
                        )}
                    >
                        {formatNumber(row.original.failed)}
                    </span>
                ),
            },
        ],
        [t, tConstants]
    );

    return (
        <GroupDashboardShell
            title={t('engageDash.title')}
            subtitle={t('engageDash.subtitle')}
            isAdmin={isAdmin}
            isLoading={q.isLoading}
            isError={q.isError}
            onRetry={() => void q.refetch()}
            actions={
                <>
                    {viewSwitch}
                    <MyButton asChild buttonType="secondary" scale="medium">
                        <CrmLink href="/engagement-engines/inbox">
                            <Tray size={16} />
                            {t('engageDash.inbox')}
                        </CrmLink>
                    </MyButton>
                    <MyButton asChild buttonType="secondary" scale="medium">
                        <CrmLink href="/engagement-engines">
                            <Lightning size={16} />
                            {t('engageDash.engines.all')}
                        </CrmLink>
                    </MyButton>
                </>
            }
        >
            <ActionCenterPanel />
            {tot && (
                <>
                    <GroupHero
                        icon={Lightning}
                        eyebrow={t('engageDash.hero.eyebrow', { days })}
                        emptyText={t('common.nothingInDays', { days })}
                        value={formatNumber(tot.completed)}
                        unit={t('engageDash.hero.unit')}
                        delta={pctChange(tot.completed, tot.prev_completed)}
                        deltaTitle={t('engageDash.hero.deltaTitle')}
                        sub={
                            tot.drafted > 0
                                ? t('engageDash.hero.sub', {
                                      drafted: formatNumber(tot.drafted),
                                      rate: formatPercent(tot.completed, tot.drafted, 0),
                                      members: formatNumber(members),
                                  })
                                : t('engageDash.hero.subNone', { members: formatNumber(members) })
                        }
                        compare={t('engageDash.hero.compare', {
                            days,
                            total: formatNumber(tot.prev_completed),
                        })}
                        days={daily.map((d) => d.day)}
                        series={[
                            {
                                key: 'drafted',
                                label: t('engageDash.hero.drafted'),
                                tint: 'primary',
                                values: daily.map((d) => d.drafted),
                            },
                            {
                                key: 'completed',
                                label: t('engageDash.hero.completed'),
                                tint: 'success',
                                values: daily.map((d) => d.completed),
                            },
                        ]}
                        range={days}
                        onRange={setDays}
                        fromDay={q.data?.from_day}
                        toDay={q.data?.to_day}
                    />
                    <StatStrip
                        deltaTitle={t('engageDash.hero.deltaTitle')}
                        items={[
                            {
                                key: 'engines',
                                icon: Lightning,
                                label: t('engageDash.stats.engines'),
                                value: `${active} / ${engines.length}`,
                                detail: t('engageDash.stats.enginesDetail', {
                                    members: formatNumber(members),
                                    holdout: formatNumber(holdout),
                                }),
                                href: '/engagement-engines',
                            },
                            {
                                key: 'drafted',
                                icon: AiMark,
                                tint: 'info',
                                label: t('engageDash.stats.drafted'),
                                value: tot.drafted,
                                delta: pctChange(tot.drafted, tot.prev_drafted),
                                detail: t('engageDash.stats.draftedDetail', {
                                    total: formatNumber(Math.round(tot.drafted / days)),
                                }),
                                spark: daily.map((d) => d.drafted),
                            },
                            {
                                key: 'failed',
                                tint: 'danger',
                                label: t('engageDash.engines.col.failed'),
                                value: tot.failed,
                                href: '/engagement-engines/inbox?filter=failed',
                            },
                            {
                                key: 'waiting',
                                icon: HourglassMedium,
                                tint: 'warning',
                                label: t('engageDash.stats.waiting'),
                                value: tot.open_now,
                                detail: t('engageDash.stats.waitingDetail', {
                                    total: formatNumber(tot.open_over_day),
                                }),
                                href: '/engagement-engines/inbox',
                            },
                        ]}
                    />
                    <InsightStrip insights={insights} />
                    <SectionCard
                        title={t('engageDash.engines.title')}
                        description={t('engageDash.engines.subtitle', { days })}
                        footer={t('engageDash.foot')}
                        flush={engines.length > 0}
                    >
                        {engines.length === 0 ? (
                            <EmptyState compact title={t('engageDash.engines.empty')} />
                        ) : (
                            <MyTable<EngineRow>
                                data={staticTableData(engines)}
                                columns={columns}
                                isLoading={false}
                                error={null}
                                currentPage={0}
                                enableColumnResizing={false}
                                enableColumnPinning={false}
                                scrollable
                            />
                        )}
                    </SectionCard>
                </>
            )}
        </GroupDashboardShell>
    );
}

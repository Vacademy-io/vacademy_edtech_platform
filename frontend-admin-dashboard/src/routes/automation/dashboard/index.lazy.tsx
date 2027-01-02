import { useMemo, useState } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import type { ColumnDef } from '@tanstack/react-table';
import { CheckCircle, FlowArrow, Lightning, Plus, WarningCircle } from '@phosphor-icons/react';
import { BarRow } from '@/components/design-system/bar-row';
import { MyButton } from '@/components/design-system/button';
import { SectionCard } from '@/components/design-system/section-card';
import { formatRelative } from '@/lib/formatters';
import { MyTable } from '@/components/design-system/table';
import { InsightStrip, StatStrip, type Insight } from '@/components/shared/crm-enhance';
import { GroupHero } from '@/components/shared/crm-enhance/group-hero';
import {
    GroupDashboardShell,
    staticTableData,
    toDate,
    useIsInstituteAdmin,
} from '@/components/shared/crm-enhance/group-dashboard-shell';
import { CrmLink } from '@/routes/dashboard/-components/crm/crm-cards';
import { formatNumber, formatPercent, pctChange } from '@/routes/dashboard/-utils/crm-dashboard';
import {
    useGroupDashboard,
    type AutomationsSections,
    type GroupRangeDays,
} from '@/services/group-dashboard';

export const Route = createLazyFileRoute('/automation/dashboard/')({
    component: AutomationDashboardPage,
});

type WorkflowRow = AutomationsSections['workflows'][number];


/**
 * Automation Dashboard: are the institute's workflows running, and which ones fail.
 * Counts every workflow run in the period (whole institute), so admins only.
 */
function AutomationDashboardPage() {
    const { t } = useTranslation('crmPages');
    const isAdmin = useIsInstituteAdmin();
    const [days, setDays] = useState<GroupRangeDays>(30);
    const q = useGroupDashboard<AutomationsSections>('automations', days, isAdmin);
    const tot = q.data?.sections.totals;
    const daily = q.data?.sections.daily ?? [];
    const workflows = useMemo(() => q.data?.sections.workflows ?? [], [q.data]);
    const failing = useMemo(
        () =>
            workflows
                .filter((w) => w.failed > 0)
                .sort((a, b) => b.failed / b.runs - a.failed / a.runs)
                .slice(0, 8),
        [workflows]
    );
    const top = workflows.slice(0, 8);
    const topMax = Math.max(1, ...top.map((w) => w.runs));

    const success = tot && tot.runs > 0 ? formatPercent(tot.runs - tot.failed, tot.runs) : '—';
    const insights: Insight[] = [];
    if (tot) {
        if (failing[0]) {
            insights.push({
                key: 'worst',
                tone: 'danger',
                title: t('autoDash.insights.worst.title', {
                    name: failing[0].name,
                    count: failing[0].failed,
                    total: formatNumber(failing[0].failed),
                }),
                text: failing[0].last_error || t('autoDash.insights.worst.text'),
                href: `/workflow/${failing[0].workflow_id}`,
            });
        } else if (tot.runs > 0) {
            insights.push({
                key: 'clean',
                tone: 'success',
                title: t('autoDash.insights.clean.title'),
                text: t('autoDash.insights.clean.text', { total: formatNumber(tot.runs) }),
            });
        }
        const idle = tot.active_workflows - tot.workflows_ran;
        if (idle > 0) {
            insights.push({
                key: 'idle',
                tone: 'warning',
                title: t('autoDash.insights.idle.title', { count: idle, total: formatNumber(idle) }),
                text: t('autoDash.insights.idle.text', { days }),
                href: '/workflow/list',
            });
        }
        if (top[0] && tot.runs > 0) {
            insights.push({
                key: 'busiest',
                tone: 'info',
                title: t('autoDash.insights.busiest.title', { name: top[0].name }),
                text: t('autoDash.insights.busiest.text', {
                    share: formatPercent(top[0].runs, tot.runs, 0),
                }),
                href: `/workflow/${top[0].workflow_id}`,
            });
        }
    }

    const columns = useMemo<ColumnDef<WorkflowRow>[]>(
        () => [
            {
                id: 'name',
                header: t('autoDash.failing.col.workflow'),
                size: 280,
                cell: ({ row }) => (
                    <CrmLink
                        href={`/workflow/${row.original.workflow_id}`}
                        className="group block min-w-0"
                    >
                        <span className="block truncate font-medium text-neutral-900 group-hover:text-primary-600">
                            {row.original.name}
                        </span>
                        <span
                            className="block truncate text-caption text-neutral-600"
                            title={row.original.last_error ?? ''}
                        >
                            {row.original.last_error || t('autoDash.failing.noError')}
                        </span>
                    </CrmLink>
                ),
            },
            {
                id: 'failed',
                header: t('autoDash.failing.col.failed'),
                size: 140,
                cell: ({ row }) => {
                    const last = toDate(row.original.last_failed_at);
                    return (
                        <span className="block">
                            <span className="block tabular-nums text-neutral-900">
                                {t('autoDash.failing.ofRuns', {
                                    failed: formatNumber(row.original.failed),
                                    runs: formatNumber(row.original.runs),
                                })}
                            </span>
                            {last && (
                                <span className="block text-caption text-neutral-600">
                                    {formatRelative(last)}
                                </span>
                            )}
                        </span>
                    );
                },
            },
            {
                id: 'rate',
                header: t('autoDash.failing.col.rate'),
                size: 90,
                cell: ({ row }) => (
                    <span className="font-medium tabular-nums text-danger-600">
                        {formatPercent(row.original.failed, row.original.runs, 0)}
                    </span>
                ),
            },
        ],
        [t]
    );

    return (
        <GroupDashboardShell
            title={t('autoDash.title')}
            subtitle={t('autoDash.subtitle')}
            isAdmin={isAdmin}
            isLoading={q.isLoading}
            isError={q.isError}
            onRetry={() => void q.refetch()}
            actions={
                <>
                    <MyButton asChild buttonType="secondary" scale="medium">
                        <CrmLink href="/workflow/list">
                        <FlowArrow size={16} />
                        {t('autoDash.allWorkflows')}
                        </CrmLink>
                    </MyButton>
                    <MyButton asChild buttonType="primary" scale="medium">
                        <CrmLink href="/workflow/create">
                        <Plus size={16} />
                        {t('autoDash.create')}
                        </CrmLink>
                    </MyButton>
                </>
            }
        >
            {tot && (
                <>
                    <GroupHero
                        icon={Lightning}
                        eyebrow={t('autoDash.hero.eyebrow', { days })}
                        emptyText={t('common.nothingInDays', { days })}
                        value={formatNumber(tot.runs)}
                        unit={t('autoDash.hero.unit')}
                        delta={pctChange(tot.runs, tot.prev_runs)}
                        deltaTitle={t('autoDash.hero.deltaTitle')}
                        sub={t('autoDash.stats.runsDetail', {
                            total: formatNumber(Math.round(tot.runs / days)),
                        })}
                        compare={t('autoDash.hero.compare', {
                            days,
                            total: formatNumber(tot.prev_runs),
                        })}
                        days={daily.map((d) => d.day)}
                        series={[
                            {
                                key: 'runs',
                                label: t('autoDash.hero.runs'),
                                tint: 'primary',
                                values: daily.map((d) => d.runs),
                            },
                            {
                                key: 'failed',
                                label: t('autoDash.hero.failed'),
                                tint: 'danger',
                                values: daily.map((d) => d.failed),
                            },
                        ]}
                        range={days}
                        onRange={setDays}
                        fromDay={q.data?.from_day}
                        toDay={q.data?.to_day}
                    />
                    <StatStrip
                        deltaTitle={t('autoDash.hero.deltaTitle')}
                        items={[
                            {
                                key: 'success',
                                icon: CheckCircle,
                                tint: 'success',
                                label: t('autoDash.stats.success'),
                                value: success,
                                detail: t('autoDash.stats.successDetail'),
                            },
                            {
                                key: 'failed',
                                icon: WarningCircle,
                                tint: 'danger',
                                label: t('autoDash.stats.failed'),
                                value: tot.failed,
                                delta: pctChange(tot.failed, tot.prev_failed),
                                lowerIsBetter: true,
                                detail: t('autoDash.stats.failedDetail', {
                                    total: failing.length,
                                }),
                                spark: daily.map((d) => d.failed),
                            },
                            {
                                key: 'active',
                                icon: FlowArrow,
                                tint: 'info',
                                label: t('autoDash.stats.active'),
                                value: tot.active_workflows,
                                detail: t('autoDash.stats.activeDetail', {
                                    total: formatNumber(tot.total_workflows),
                                }),
                                href: '/workflow/list',
                            },
                        ]}
                    />
                    <InsightStrip insights={insights} />
                    <div className="grid gap-4 xl:grid-cols-2">
                        <SectionCard
                            title={t('autoDash.failing.title')}
                            description={t('autoDash.failing.subtitle')}
                            flush={failing.length > 0}
                        >
                            {failing.length === 0 ? (
                                <p className="text-body text-neutral-600">
                                    {t('autoDash.failing.empty')}
                                </p>
                            ) : (
                                <MyTable<WorkflowRow>
                                    data={staticTableData(failing)}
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
                        <SectionCard
                            title={t('autoDash.top.title')}
                            description={t('autoDash.top.subtitle')}
                        >
                            {top.length === 0 ? (
                                <p className="text-body text-neutral-600">
                                    {t('autoDash.top.empty')}
                                </p>
                            ) : (
                                <div className="-my-1.5">
                                    {top.map((w) => (
                                        <BarRow
                                            key={w.workflow_id}
                                            stacked
                                            href={`/workflow/${w.workflow_id}`}
                                            label={w.name}
                                            value={w.runs}
                                            max={topMax}
                                            hint={t('autoDash.top.success', {
                                                rate: formatPercent(w.runs - w.failed, w.runs),
                                            })}
                                        />
                                    ))}
                                </div>
                            )}
                        </SectionCard>
                    </div>
                    <p className="text-caption text-neutral-600">{t('autoDash.foot')}</p>
                </>
            )}
        </GroupDashboardShell>
    );
}

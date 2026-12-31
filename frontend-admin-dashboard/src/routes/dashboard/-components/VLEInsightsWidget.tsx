import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { Skeleton } from '@/components/ui/skeleton';
import {
    getSubOrgsWithDetails,
    type SubOrgListItem,
} from '@/routes/manage-custom-teams/-services/custom-team-services';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { CardLink } from '@/components/design-system/card-link';
import { CHART, ChartKey } from '@/components/design-system/charts/chart-kit';
import { TrendChart } from '@/components/design-system/charts/trend-chart';
import { Meter } from '@/components/design-system/meter';
import { SectionCard } from '@/components/design-system/section-card';
import { SplitBar } from '@/components/design-system/split-bar';

const nfmt = (n: number) => n.toLocaleString('en-IN');

const buildMonths = (t: TFunction): string[] => [
    t('months.jan'),
    t('months.feb'),
    t('months.mar'),
    t('months.apr'),
    t('months.may'),
    t('months.jun'),
    t('months.jul'),
    t('months.aug'),
    t('months.sep'),
    t('months.oct'),
    t('months.nov'),
    t('months.dec'),
];

const toTime = (v: string | number | null | undefined): number | null => {
    if (v == null) return null;
    if (typeof v === 'number') return v < 1e12 ? v * 1000 : v;
    const t = Date.parse(v);
    return Number.isNaN(t) ? null : t;
};

const buildPlanMeta =
    (t: TFunction) =>
    (k: string): { label: string; color: string } => {
        switch (k) {
            case 'ACTIVE':
                return { label: t('planStatus.active'), color: CHART.good };
            case 'PENDING':
                return { label: t('planStatus.pending'), color: CHART.warning };
            case 'EXPIRED':
                return { label: t('planStatus.expired'), color: CHART.bad };
            case 'INACTIVE':
                return { label: t('planStatus.inactive'), color: CHART.previous };
            case 'NONE':
                return { label: t('planStatus.none'), color: CHART.previous };
            default:
                return {
                    label: k.charAt(0) + k.slice(1).toLowerCase(),
                    color: CHART.other,
                };
        }
    };

/**
 * PARENT-admin VLE network analytics in one card: plan-status mix (donut),
 * network seat utilisation (bar) and registration growth (area). All derived
 * from the shared getSubOrgsWithDetails list (same cache key as Manage VLEs /
 * the snapshot + geography widgets — one fetch). Hides when there are no VLEs.
 */
export default function VLEInsightsWidget() {
    const instituteId = getCurrentInstituteId();
    const { t } = useTranslation('dashboardVLEInsightsWidget');
    const planMeta = useMemo(() => buildPlanMeta(t), [t]);
    const months = useMemo(() => buildMonths(t), [t]);

    const { data, isLoading, isError } = useQuery({
        queryKey: ['sub-orgs-with-details', instituteId],
        queryFn: () => getSubOrgsWithDetails(instituteId || undefined),
        enabled: !!instituteId,
        staleTime: 5 * 60_000,
        retry: false,
    });
    const items = useMemo<SubOrgListItem[]>(() => data?.content ?? [], [data]);

    const plan = useMemo(() => {
        const m = new Map<string, number>();
        for (const it of items) {
            const key = (it.plan_status ?? '').toUpperCase().trim() || 'NONE';
            m.set(key, (m.get(key) ?? 0) + 1);
        }
        return [...m.entries()]
            .map(([k, value]) => ({ key: k, value, ...planMeta(k) }))
            .sort((a, b) => b.value - a.value);
    }, [items, planMeta]);

    const seats = useMemo(() => {
        let used = 0;
        let total = 0;
        for (const it of items) {
            used += it.used_seats ?? 0;
            total += it.total_seats ?? 0;
        }
        return { used, total, pct: total > 0 ? Math.round((used / total) * 100) : 0 };
    }, [items]);

    const growth = useMemo(() => {
        // Last 6 calendar months of new registrations.
        const buckets = new Map<string, number>();
        for (const it of items) {
            const t = toTime(it.created_at);
            if (t == null) continue;
            const d = new Date(t);
            const key = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
            buckets.set(key, (buckets.get(key) ?? 0) + 1);
        }
        const now = new Date();
        const out: { label: string; count: number }[] = [];
        for (let i = 5; i >= 0; i--) {
            const d = new Date(now.getFullYear(), now.getMonth() - i, 1);
            const key = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
            out.push({ label: months[d.getMonth()] ?? '', count: buckets.get(key) ?? 0 });
        }
        return out;
    }, [items, months]);

    const plural = getTerminologyPlural(OtherTerms.SubOrg, SystemTerms.SubOrg);
    const totalPlan = plan.reduce((s, p) => s + p.value, 0);

    if (isError || (!isLoading && items.length === 0)) return null;

    return (
        <SectionCard
            title={t('heading', { plural })}
            description={t('subtitle')}
            actions={<CardLink href="/manage-custom-teams">{t('manage')}</CardLink>}
            flush={!isLoading}
        >
            {isLoading ? (
                <Skeleton className="h-44 w-full rounded-md" />
            ) : (
                <div className="grid grid-cols-1 divide-y divide-neutral-200 lg:grid-cols-3 lg:divide-x lg:divide-y-0 rtl:lg:divide-x-reverse">
                    <div className="flex flex-col gap-3 p-4 md:px-5">
                        <h3 className="text-body font-semibold text-neutral-900">
                            {t('planStatus.title')}
                        </h3>
                        <SplitBar parts={plan} label={t('planStatus.title')} />
                        <ul className="flex flex-col gap-1">
                            {plan.slice(0, 5).map((p) => (
                                <li key={p.key} className="flex items-center gap-2 text-body">
                                    <ChartKey color={p.color} />
                                    <span className="min-w-0 flex-1 truncate text-neutral-700">
                                        {p.label}
                                    </span>
                                    <span className="font-semibold tabular-nums text-neutral-900">
                                        {nfmt(p.value)}
                                    </span>
                                    <span className="w-10 text-end text-caption tabular-nums text-neutral-500">
                                        {totalPlan > 0
                                            ? `${Math.round((p.value / totalPlan) * 100)}%`
                                            : ''}
                                    </span>
                                </li>
                            ))}
                        </ul>
                    </div>

                    <div className="flex flex-col gap-3 p-4 md:px-5">
                        <h3 className="text-body font-semibold text-neutral-900">
                            {t('seatUtilization.title')}
                        </h3>
                        <div className="flex flex-wrap items-baseline gap-x-2">
                            <span className="text-h2 text-neutral-900">{seats.pct}%</span>
                            <span className="text-caption text-neutral-600">
                                {t('seatUtilization.seatsFraction', {
                                    used: nfmt(seats.used),
                                    total: nfmt(seats.total),
                                })}
                            </span>
                        </div>
                        <Meter value={seats.pct} />
                        <p className="text-caption text-neutral-600">
                            {t('seatUtilization.seatsAvailable', {
                                count: Math.max(seats.total - seats.used, 0),
                                formatted: nfmt(Math.max(seats.total - seats.used, 0)),
                            })}
                        </p>
                    </div>

                    <div className="flex flex-col gap-3 p-4 md:px-5">
                        <h3 className="text-body font-semibold text-neutral-900">
                            {t('growth.title')}
                        </h3>
                        <TrendChart
                            data={growth}
                            x="label"
                            series={[{ key: 'count', label: t('growth.tooltipLabel', { plural }) }]}
                            label={t('growth.title')}
                            className="h-32"
                        />
                    </div>
                </div>
            )}
        </SectionCard>
    );
}

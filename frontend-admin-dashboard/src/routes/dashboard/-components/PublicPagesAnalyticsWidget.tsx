import { useMemo, useState } from 'react';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import {
    Browsers,
    ChartLineUp,
    CurrencyCircleDollar,
    GraduationCap,
    Percent,
    UserPlus,
    Users,
    type Icon,
} from '@phosphor-icons/react';
import {
    Area,
    AreaChart,
    CartesianGrid,
    Cell,
    Pie,
    PieChart,
    ResponsiveContainer,
    Tooltip,
    XAxis,
    YAxis,
} from 'recharts';
import { Card } from '@/components/ui/card';
import { Skeleton } from '@/components/ui/skeleton';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { cn } from '@/lib/utils';
import {
    entityKey,
    fetchPublicPagesAnalytics,
    PUBLIC_PAGES_RANGES,
    type PublicPagesAnalytics,
    type PublicPagesFilter,
    type PublicPagesLink,
    type PublicPagesRange,
    type PublicPagesTypeFilter,
} from '../-services/public-pages-analytics';
import { PublicPagesFilterBar } from './PublicPagesFilterBar';

/** One colour per page family, shared by the donut, its legend and the link badges. */
const PAGE_TYPE_COLOR: Record<string, string> = {
    invite: 'hsl(var(--primary-500))',
    product_page: 'hsl(var(--info-500))',
    audience_form: 'hsl(var(--warning-500))',
    invoice_payment: 'hsl(var(--success-500))',
    payment_result: 'hsl(var(--success-300))',
};

const SERIES = {
    visitors: 'hsl(var(--primary-500))',
    leads: 'hsl(var(--warning-500))',
    enrolments: 'hsl(var(--success-500))',
};

const TOOLTIP_STYLE = {
    borderRadius: 8,
    border: '1px solid hsl(var(--border))',
    fontSize: 12,
    boxShadow: '0 4px 12px rgba(0,0,0,0.06)',
};

const pct = (part: number, whole: number) => (whole > 0 ? (part / whole) * 100 : 0);

function Kpi({
    icon: I,
    label,
    value,
    sub,
    tone,
    loading,
}: {
    icon: Icon;
    label: string;
    value: string;
    sub?: string;
    tone: string;
    loading: boolean;
}) {
    return (
        <div className="min-w-0 rounded-xl border border-neutral-200 bg-white p-3">
            <div className="flex items-center gap-2">
                <span className={cn('flex size-7 shrink-0 items-center justify-center rounded-lg', tone)}>
                    <I size={14} weight="duotone" />
                </span>
                <span className="truncate text-xs font-medium text-neutral-500">{label}</span>
            </div>
            {loading ? (
                <Skeleton className="mt-2 h-7 w-20" />
            ) : (
                <div className="mt-1.5 truncate text-2xl font-semibold tabular-nums text-neutral-900">
                    {value}
                </div>
            )}
            {sub && !loading && <div className="truncate text-xs text-neutral-400">{sub}</div>}
        </div>
    );
}

/** Visitors down to paid, each bar as a share of visitors. */
function Funnel({ data, nf }: { data: PublicPagesAnalytics; nf: (n: number) => string }) {
    const { t } = useTranslation('dashboardPublicPagesWidget');
    const steps = [
        { key: 'visitors', value: data.visitors, color: 'bg-primary-500' },
        { key: 'formStarts', value: data.formStarts, color: 'bg-primary-300' },
        { key: 'leads', value: data.leads, color: 'bg-warning-500' },
        { key: 'checkouts', value: data.checkouts, color: 'bg-info-500' },
        { key: 'enrolments', value: data.purchases + data.signups, color: 'bg-success-500' },
    ];
    const top = Math.max(1, data.visitors);
    return (
        <div className="space-y-2.5">
            {steps.map((s) => {
                const width = Math.min(100, Math.max(s.value > 0 ? 2 : 0, pct(s.value, top)));
                return (
                    <div key={s.key}>
                        <div className="mb-1 flex items-baseline justify-between gap-2 text-xs">
                            <span className="text-neutral-600">{t(`funnel.${s.key}`)}</span>
                            <span className="tabular-nums text-neutral-900">
                                <span className="font-semibold">{nf(s.value)}</span>
                                {s.key !== 'visitors' && (
                                    <span className="ms-1.5 text-neutral-400">
                                        {pct(s.value, data.visitors).toFixed(1)}%
                                    </span>
                                )}
                            </span>
                        </div>
                        <div className="h-2.5 overflow-hidden rounded-full bg-neutral-100">
                            <div
                                className={cn('h-full rounded-full', s.color)}
                                style={{ width: `${width}%` }} // design-lint-ignore: data-driven bar width
                            />
                        </div>
                    </div>
                );
            })}
        </div>
    );
}

/**
 * Visits, the funnel and enrolments for the institute's public pages: invite
 * links, product pages, audience forms and payment pages. First-party data, so
 * it fills without any GA4 or Pixel setup.
 */
export default function PublicPagesAnalyticsWidget({
    showTitle = true,
}: {
    /** Off on the Website & Forms Analytics page, whose header already names it. */
    showTitle?: boolean;
}) {
    const instituteId = getCurrentInstituteId();
    const { t, i18n } = useTranslation('dashboardPublicPagesWidget');
    const locale = i18n.language || 'en';
    const [days, setDays] = useState<PublicPagesRange>(30);
    const [types, setTypes] = useState<PublicPagesTypeFilter[]>([]);
    const [picked, setPicked] = useState<PublicPagesLink[]>([]);

    const filter: PublicPagesFilter = {
        pageTypes: types,
        entities: picked.map(entityKey),
    };
    // Order-independent, so picking A then B shares a cache entry with B then A.
    const filterKey = [[...types].sort().join(','), [...(filter.entities ?? [])].sort().join(',')];

    const { data, isLoading, isError } = useQuery({
        queryKey: ['public-pages-analytics', instituteId, days, ...filterKey],
        queryFn: () => fetchPublicPagesAnalytics(instituteId || '', days, filter),
        enabled: !!instituteId,
        staleTime: 60_000,
        retry: false,
        // The current numbers (and the picker list) stay up while a filter loads.
        placeholderData: keepPreviousData,
    });

    const nf = useMemo(() => {
        const f = new Intl.NumberFormat(locale);
        return (n: number) => f.format(n);
    }, [locale]);

    const dayLabel = useMemo(() => {
        const f = new Intl.DateTimeFormat(locale, { day: 'numeric', month: 'short' });
        return (iso: string) => {
            const d = new Date(`${iso}T00:00:00`);
            return Number.isNaN(d.getTime()) ? iso : f.format(d);
        };
    }, [locale]);

    const chartData = useMemo(
        () => (data?.daily ?? []).map((p) => ({ ...p, label: dayLabel(p.day) })),
        [data, dayLabel]
    );

    const pieData = useMemo(
        () =>
            (data?.pageTypes ?? [])
                .filter((p) => p.views > 0 || p.leads > 0 || p.enrolments > 0)
                .map((p) => ({
                    key: p.name,
                    name: t(`pageTypes.${p.name}`, { defaultValue: p.name }),
                    value: p.visitors || p.views || p.leads + p.enrolments,
                })),
        [data, t]
    );

    if (isError) return null;

    const enrolments = (data?.purchases ?? 0) + (data?.signups ?? 0);
    const visitors = data?.visitors ?? 0;
    const conversion = visitors > 0 ? `${pct(enrolments, visitors).toFixed(1)}%` : '—';
    const topRevenue = data?.revenue?.[0];
    const money = (amount: number, currency: string) => {
        try {
            return new Intl.NumberFormat(locale, {
                style: 'currency',
                currency,
                maximumFractionDigits: 0,
            }).format(amount);
        } catch {
            return `${currency} ${nf(Math.round(amount))}`;
        }
    };
    const empty =
        !isLoading &&
        !!data &&
        data.views === 0 &&
        data.leads === 0 &&
        enrolments === 0 &&
        data.formStarts === 0;
    const sourceMax = Math.max(1, ...(data?.sources ?? []).map((s) => s.views || s.leads));

    return (
        <Card className="p-4 shadow-sm">
            {/* Header + range */}
            <div
                className={cn(
                    'flex flex-col gap-3 sm:flex-row sm:items-center',
                    showTitle ? 'sm:justify-between' : 'sm:justify-end'
                )}
            >
                {showTitle && (
                <div className="flex min-w-0 items-center gap-2">
                    <span className="flex size-7 shrink-0 items-center justify-center rounded-lg bg-primary-50 text-primary-500">
                        <Browsers size={14} weight="duotone" />
                    </span>
                    <div className="min-w-0">
                        <h3 className="line-clamp-1 text-sm font-semibold text-neutral-900">{t('heading')}</h3>
                        <p className="line-clamp-1 text-xs text-neutral-500">
                            {t('subtitle', { count: days })}
                        </p>
                    </div>
                </div>
                )}
                <div
                    role="group"
                    aria-label={t('rangeGroup')}
                    className="flex shrink-0 items-center gap-0.5 rounded-lg border border-neutral-200 bg-neutral-50 p-0.5"
                >
                    {PUBLIC_PAGES_RANGES.map((r) => (
                        <button
                            key={r}
                            type="button"
                            onClick={() => setDays(r)}
                            aria-pressed={days === r}
                            className={cn(
                                'cursor-pointer rounded-md px-2.5 py-1 text-xs font-medium transition-colors',
                                days === r
                                    ? 'bg-primary-500 text-white shadow-sm'
                                    : 'text-neutral-600 hover:bg-neutral-100'
                            )}
                        >
                            {t('range', { count: r })}
                        </button>
                    ))}
                </div>
            </div>

            <PublicPagesFilterBar
                types={types}
                onTypes={setTypes}
                picked={picked}
                onPicked={setPicked}
                entities={data?.entities ?? []}
            />

            {empty ? (
                <div className="mt-4 flex flex-col items-center justify-center gap-2 rounded-xl border border-dashed border-neutral-200 py-10 text-neutral-400">
                    <ChartLineUp size={28} weight="duotone" />
                    <span className="text-sm text-neutral-600">{t('empty.title')}</span>
                    <span className="max-w-sm text-center text-xs">{t('empty.body')}</span>
                </div>
            ) : (
                <>
                    {/* KPIs */}
                    <div className="mt-4 grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-5">
                        <Kpi
                            icon={Users}
                            label={t('kpi.visitors')}
                            value={nf(visitors)}
                            sub={t('kpi.views', { formatted: nf(data?.views ?? 0) })}
                            tone="bg-primary-50 text-primary-500"
                            loading={isLoading}
                        />
                        <Kpi
                            icon={UserPlus}
                            label={t('kpi.leads')}
                            value={nf(data?.leads ?? 0)}
                            sub={t('kpi.formStarts', { formatted: nf(data?.formStarts ?? 0) })}
                            tone="bg-warning-50 text-warning-600"
                            loading={isLoading}
                        />
                        <Kpi
                            icon={GraduationCap}
                            label={t('kpi.enrolments')}
                            value={nf(enrolments)}
                            sub={t('kpi.paidFree', {
                                paid: nf(data?.purchases ?? 0),
                                free: nf(data?.signups ?? 0),
                            })}
                            tone="bg-success-50 text-success-600"
                            loading={isLoading}
                        />
                        <Kpi
                            icon={CurrencyCircleDollar}
                            label={t('kpi.revenue')}
                            value={topRevenue ? money(topRevenue.amount, topRevenue.currency) : '—'}
                            sub={
                                (data?.revenue?.length ?? 0) > 1
                                    ? t('kpi.moreCurrencies', { count: (data?.revenue?.length ?? 1) - 1 })
                                    : undefined
                            }
                            tone="bg-info-50 text-info-600"
                            loading={isLoading}
                        />
                        <Kpi
                            icon={Percent}
                            label={t('kpi.conversion')}
                            value={conversion}
                            sub={t('kpi.conversionSub')}
                            tone="bg-primary-50 text-primary-500"
                            loading={isLoading}
                        />
                    </div>

                    {/* Trend + funnel */}
                    <div className="mt-4 grid gap-4 lg:grid-cols-3">
                        <div className="min-w-0 rounded-xl border border-neutral-200 p-3 lg:col-span-2">
                            <div className="flex flex-wrap items-center justify-between gap-2">
                                <span className="text-xs font-semibold text-neutral-700">{t('trend.title')}</span>
                                <div className="flex items-center gap-3 text-xs text-neutral-500">
                                    {(['visitors', 'leads', 'enrolments'] as const).map((k) => (
                                        <span key={k} className="flex items-center gap-1.5">
                                            <span
                                                className="size-2 rounded-full"
                                                style={{ background: SERIES[k] }} // design-lint-ignore: legend swatch matches chart series token
                                            />
                                            {t(`trend.${k}`)}
                                        </span>
                                    ))}
                                </div>
                            </div>
                            <div className="mt-2 h-52 w-full">
                                {isLoading ? (
                                    <Skeleton className="size-full rounded-md" />
                                ) : (
                                    <ResponsiveContainer width="100%" height="100%">
                                        <AreaChart data={chartData} margin={{ top: 6, right: 6, bottom: 0, left: 0 }}>
                                            <defs>
                                                {(['visitors', 'leads', 'enrolments'] as const).map((k) => (
                                                    <linearGradient key={k} id={`pp-${k}`} x1="0" y1="0" x2="0" y2="1">
                                                        <stop offset="0%" stopColor={SERIES[k]} stopOpacity={0.22} />
                                                        <stop offset="100%" stopColor={SERIES[k]} stopOpacity={0.02} />
                                                    </linearGradient>
                                                ))}
                                            </defs>
                                            <CartesianGrid strokeDasharray="3 3" stroke="hsl(var(--border))" vertical={false} />
                                            <XAxis
                                                dataKey="label"
                                                tick={{ fontSize: 10, fill: 'hsl(var(--muted-foreground))' }}
                                                tickLine={false}
                                                axisLine={false}
                                                minTickGap={24}
                                            />
                                            <YAxis
                                                allowDecimals={false}
                                                tick={{ fontSize: 10, fill: 'hsl(var(--muted-foreground))' }}
                                                tickLine={false}
                                                axisLine={false}
                                                width={40}
                                            />
                                            <Tooltip
                                                contentStyle={TOOLTIP_STYLE}
                                                formatter={(v: number, key: string) => [nf(v), t(`trend.${key}`)]}
                                            />
                                            {(['visitors', 'leads', 'enrolments'] as const).map((k) => (
                                                <Area
                                                    key={k}
                                                    type="monotone"
                                                    dataKey={k}
                                                    stroke={SERIES[k]}
                                                    strokeWidth={2}
                                                    fill={`url(#pp-${k})`}
                                                />
                                            ))}
                                        </AreaChart>
                                    </ResponsiveContainer>
                                )}
                            </div>
                        </div>

                        <div className="min-w-0 rounded-xl border border-neutral-200 p-3">
                            <span className="text-xs font-semibold text-neutral-700">{t('funnel.title')}</span>
                            <div className="mt-3">
                                {isLoading || !data ? (
                                    <Skeleton className="h-48 w-full rounded-md" />
                                ) : (
                                    <Funnel data={data} nf={nf} />
                                )}
                            </div>
                        </div>
                    </div>

                    {/* Top links + mix */}
                    <div className="mt-4 grid gap-4 lg:grid-cols-3">
                        <div className="min-w-0 rounded-xl border border-neutral-200 p-3 lg:col-span-2">
                            <span className="text-xs font-semibold text-neutral-700">{t('links.title')}</span>
                            {isLoading ? (
                                <Skeleton className="mt-3 h-40 w-full rounded-md" />
                            ) : (data?.links ?? []).length === 0 ? (
                                <p className="py-8 text-center text-xs text-neutral-400">{t('links.empty')}</p>
                            ) : (
                                <div className="mt-2 overflow-x-auto">
                                    <table className="w-full text-xs">
                                        <thead>
                                            <tr className="border-b border-neutral-100 text-start text-neutral-400">
                                                <th className="w-1/2 py-2 pe-2 text-start font-medium">{t('links.name')}</th>
                                                <th className="px-2 py-2 text-end font-medium">{t('links.visitors')}</th>
                                                <th className="px-2 py-2 text-end font-medium">{t('links.leads')}</th>
                                                <th className="px-2 py-2 text-end font-medium">{t('links.enrolments')}</th>
                                                <th className="py-2 ps-2 text-end font-medium">{t('links.conversion')}</th>
                                            </tr>
                                        </thead>
                                        <tbody>
                                            {(data?.links ?? []).slice(0, 8).map((l) => {
                                                const enrolRate = pct(l.enrolments, l.visitors);
                                                return (
                                                    <tr
                                                        key={`${l.pageType}:${l.entityId}`}
                                                        // A row adds that link or form to the picked ones.
                                                        onClick={() =>
                                                            setPicked((prev) =>
                                                                prev.some((p) => entityKey(p) === entityKey(l))
                                                                    ? prev
                                                                    : [...prev, l]
                                                            )
                                                        }
                                                        className="cursor-pointer border-b border-neutral-50 last:border-0 hover:bg-neutral-50"
                                                    >
                                                        <td className="max-w-0 py-2 pe-2">
                                                            <div className="flex min-w-0 items-center gap-2">
                                                                <span
                                                                    className="size-2 shrink-0 rounded-full"
                                                                    style={{ background: PAGE_TYPE_COLOR[l.pageType] }} // design-lint-ignore: page-type colour token
                                                                />
                                                                <div className="min-w-0">
                                                                    <div className="truncate font-medium text-neutral-800" title={l.name || l.entityId}>
                                                                        {l.name || l.entityId}
                                                                    </div>
                                                                    <div className="truncate text-neutral-400">
                                                                        {t(`pageTypes.${l.pageType}`, { defaultValue: l.pageType })}
                                                                    </div>
                                                                </div>
                                                            </div>
                                                        </td>
                                                        <td className="px-2 py-2 text-end tabular-nums text-neutral-700">{nf(l.visitors)}</td>
                                                        <td className="px-2 py-2 text-end tabular-nums text-neutral-700">{nf(l.leads)}</td>
                                                        <td className="px-2 py-2 text-end tabular-nums text-neutral-700">{nf(l.enrolments)}</td>
                                                        <td className="py-2 ps-2 text-end">
                                                            <span
                                                                className={cn(
                                                                    'rounded-full px-2 py-0.5 tabular-nums',
                                                                    enrolRate >= 5
                                                                        ? 'bg-success-50 text-success-600'
                                                                        : enrolRate > 0
                                                                          ? 'bg-warning-50 text-warning-600'
                                                                          : 'bg-neutral-100 text-neutral-500'
                                                                )}
                                                            >
                                                                {l.visitors > 0 ? `${enrolRate.toFixed(1)}%` : '—'}
                                                            </span>
                                                        </td>
                                                    </tr>
                                                );
                                            })}
                                        </tbody>
                                    </table>
                                </div>
                            )}
                        </div>

                        <div className="flex min-w-0 flex-col gap-4 rounded-xl border border-neutral-200 p-3">
                            <div>
                                <span className="text-xs font-semibold text-neutral-700">{t('mix.title')}</span>
                                {isLoading ? (
                                    <Skeleton className="mt-3 h-32 w-full rounded-md" />
                                ) : pieData.length === 0 ? (
                                    <p className="py-6 text-center text-xs text-neutral-400">{t('links.empty')}</p>
                                ) : (
                                    <div className="mt-1 flex items-center gap-3">
                                        <div className="size-28 shrink-0">
                                            <ResponsiveContainer width="100%" height="100%">
                                                <PieChart>
                                                    <Pie
                                                        data={pieData}
                                                        dataKey="value"
                                                        nameKey="name"
                                                        innerRadius="60%"
                                                        outerRadius="100%"
                                                        paddingAngle={2}
                                                        stroke="none"
                                                    >
                                                        {pieData.map((p) => (
                                                            <Cell key={p.key} fill={PAGE_TYPE_COLOR[p.key] ?? 'hsl(var(--neutral-300))'} />
                                                        ))}
                                                    </Pie>
                                                    <Tooltip contentStyle={TOOLTIP_STYLE} formatter={(v: number) => nf(v)} />
                                                </PieChart>
                                            </ResponsiveContainer>
                                        </div>
                                        <ul className="min-w-0 flex-1 space-y-1.5 text-xs">
                                            {pieData.map((p) => (
                                                <li key={p.key} className="flex items-center justify-between gap-2">
                                                    <span className="flex min-w-0 items-center gap-1.5 text-neutral-600">
                                                        <span
                                                            className="size-2 shrink-0 rounded-full"
                                                            style={{ background: PAGE_TYPE_COLOR[p.key] }} // design-lint-ignore: page-type colour token
                                                        />
                                                        <span className="truncate">{p.name}</span>
                                                    </span>
                                                    <span className="tabular-nums text-neutral-900">{nf(p.value)}</span>
                                                </li>
                                            ))}
                                        </ul>
                                    </div>
                                )}
                            </div>

                            <div>
                                <span className="text-xs font-semibold text-neutral-700">{t('sources.title')}</span>
                                {isLoading ? (
                                    <Skeleton className="mt-3 h-24 w-full rounded-md" />
                                ) : (data?.sources ?? []).length === 0 ? (
                                    <p className="py-6 text-center text-xs text-neutral-400">{t('links.empty')}</p>
                                ) : (
                                    <div className="mt-2 space-y-1.5">
                                        {(data?.sources ?? []).slice(0, 5).map((s) => (
                                            <div key={s.name} className="flex items-center gap-2 text-xs">
                                                <span className="w-24 shrink-0 truncate text-neutral-600" title={s.name}>
                                                    {s.name === 'direct' ? t('sources.direct') : s.name}
                                                </span>
                                                <div className="h-2 flex-1 overflow-hidden rounded-full bg-neutral-100">
                                                    <div
                                                        className="h-full rounded-full bg-primary-300"
                                                        style={{ width: `${Math.round(((s.views || s.leads) / sourceMax) * 100)}%` }} // design-lint-ignore: data-driven bar width
                                                    />
                                                </div>
                                                <span className="w-10 shrink-0 text-end tabular-nums text-neutral-700">
                                                    {nf(s.views)}
                                                </span>
                                            </div>
                                        ))}
                                    </div>
                                )}
                            </div>
                        </div>
                    </div>
                </>
            )}
        </Card>
    );
}

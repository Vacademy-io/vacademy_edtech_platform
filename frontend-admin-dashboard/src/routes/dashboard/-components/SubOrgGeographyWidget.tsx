import { useMemo, useState } from 'react';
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
import IndiaStateMap, { normalizeState } from './IndiaStateMap';
import { BarRow } from '@/components/design-system/bar-row';
import { CardLink } from '@/components/design-system/card-link';
import { SectionCard } from '@/components/design-system/section-card';
import { Segmented } from '@/components/design-system/segmented';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { Input } from '@/components/ui/input';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';

type GeoDim = 'state' | 'city' | 'pincode';

interface GeoGroup {
    key: string;
    label: string;
    count: number;
    active: number;
    usedSeats: number;
    totalSeats: number;
}

const NONE_KEY = '__none__';
const nfmt = (n: number) => n.toLocaleString('en-IN');
const norm = (s: string | null | undefined): string => (s ?? '').trim();

// Registration-date filter for the VLE list (by created_at). 'all' = no filter.
type GeoRange = 'all' | '24h' | '3d' | '7d' | 'custom';
const buildGeoRanges = (t: TFunction): { key: GeoRange; label: string; days: number | null }[] => [
    { key: 'all', label: t('dateRange.all'), days: null },
    { key: '24h', label: t('dateRange.last24h'), days: 1 },
    { key: '3d', label: t('dateRange.last3d'), days: 3 },
    { key: '7d', label: t('dateRange.last7d'), days: 7 },
    { key: 'custom', label: t('dateRange.custom'), days: null },
];

/** Parse a created_at that may be an ISO string or an epoch (s or ms) → millis. */
const toTime = (v: string | number | null | undefined): number | null => {
    if (v == null) return null;
    if (typeof v === 'number') return v < 1e12 ? v * 1000 : v;
    const t = Date.parse(v);
    return Number.isNaN(t) ? null : t;
};

const buildDims = (t: TFunction): { key: GeoDim; label: string }[] => [
    { key: 'state', label: t('dims.state') },
    { key: 'city', label: t('dims.city') },
    { key: 'pincode', label: t('dims.pincode') },
];

const pick = (it: SubOrgListItem, dim: GeoDim): string =>
    dim === 'state' ? norm(it.state) : dim === 'city' ? norm(it.city) : norm(it.pincode);

function aggregate(items: SubOrgListItem[], dim: GeoDim, t: TFunction): GeoGroup[] {
    const map = new Map<string, GeoGroup>();
    for (const it of items) {
        const raw = pick(it, dim);
        const key = raw.length ? raw : NONE_KEY;
        const g =
            map.get(key) ??
            { key, label: key === NONE_KEY ? t('notSpecified') : raw, count: 0, active: 0, usedSeats: 0, totalSeats: 0 };
        g.count += 1;
        if (norm(it.status).toUpperCase() === 'ACTIVE') g.active += 1;
        g.usedSeats += it.used_seats ?? 0;
        g.totalSeats += it.total_seats ?? 0;
        map.set(key, g);
    }
    // Real locations first (by count), "Not specified" always last.
    return [...map.values()].sort((a, b) => {
        if (a.key === NONE_KEY) return 1;
        if (b.key === NONE_KEY) return -1;
        return b.count - a.count;
    });
}

interface MiniStat {
    label: string;
    value: string;
}

/**
 * PARENT-admin view: where the institute's sub-orgs are located, grouped by
 * state / city / pincode. KPI mini-stats + a top-locations bar chart + a full
 * breakdown table. Data is the same `getSubOrgsWithDetails` list the Manage VLEs
 * page uses (shared cache key), whose rows carry the spawned org's address.
 * Sub-orgs whose registration link never collected an address fall into a
 * "Not specified" bucket. Hides when the institute has no sub-orgs.
 */
export default function SubOrgGeographyWidget() {
    const { t } = useTranslation('dashboardSubOrgGeographyWidget');
    const instituteId = getCurrentInstituteId();
    const [dim, setDim] = useState<GeoDim>('state');
    const [range, setRange] = useState<GeoRange>('all');
    const [customFrom, setCustomFrom] = useState('');
    const [customTo, setCustomTo] = useState('');

    const DIMS = useMemo(() => buildDims(t), [t]);
    const GEO_RANGES = useMemo(() => buildGeoRanges(t), [t]);
    const topLocationsLabels: Record<GeoDim, string> = useMemo(
        () => ({
            state: t('topLocations.state'),
            city: t('topLocations.city'),
            pincode: t('topLocations.pincode'),
        }),
        [t]
    );

    const { data, isLoading, isError } = useQuery({
        queryKey: ['sub-orgs-with-details', instituteId],
        queryFn: () => getSubOrgsWithDetails(instituteId || undefined),
        enabled: !!instituteId,
        staleTime: 5 * 60_000,
        retry: false,
    });

    const items = useMemo<SubOrgListItem[]>(() => data?.content ?? [], [data]);

    // Apply the registration-date filter. 'all' passes everything through.
    const filteredItems = useMemo(() => {
        if (range === 'all') return items;
        let start = -Infinity;
        let end = Infinity;
        if (range === 'custom') {
            if (customFrom) start = new Date(`${customFrom}T00:00:00`).getTime();
            if (customTo) end = new Date(`${customTo}T23:59:59`).getTime();
        } else {
            const days = GEO_RANGES.find((r) => r.key === range)?.days ?? 1;
            start = Date.now() - days * 86_400_000;
        }
        return items.filter((it) => {
            const ts = toTime(it.created_at);
            return ts != null && ts >= start && ts <= end;
        });
    }, [items, range, customFrom, customTo, GEO_RANGES]);

    const groups = useMemo(() => aggregate(filteredItems, dim, t), [filteredItems, dim, t]);
    // Sub-org count per (normalized) state — drives the India choropleth.
    const stateCounts = useMemo(() => {
        const m = new Map<string, number>();
        for (const it of filteredItems) {
            const key = normalizeState(pick(it, 'state'));
            if (key) m.set(key, (m.get(key) ?? 0) + 1);
        }
        return m;
    }, [filteredItems]);

    const stats = useMemo<MiniStat[]>(() => {
        const distinct = (d: GeoDim) =>
            new Set(filteredItems.map((i) => pick(i, d)).filter((v) => v.length)).size;
        const located = filteredItems.filter(
            (i) => pick(i, 'state') || pick(i, 'city') || pick(i, 'pincode')
        ).length;
        return [
            { label: t('stats.states'), value: nfmt(distinct('state')) },
            { label: t('stats.cities'), value: nfmt(distinct('city')) },
            { label: t('stats.pincodes'), value: nfmt(distinct('pincode')) },
            { label: t('stats.located'), value: `${nfmt(located)}/${nfmt(filteredItems.length)}` },
        ];
    }, [filteredItems, t]);

    const subOrgPlural = getTerminologyPlural(OtherTerms.SubOrg, SystemTerms.SubOrg);

    // Hide entirely when there are no sub-orgs (matches SubOrgOverviewWidget).
    if (isError || (!isLoading && items.length === 0)) return null;

    const top = groups.slice(0, 8);
    const biggest = Math.max(1, ...top.map((g) => g.count));

    return (
        <SectionCard
            title={t('header.title', { term: subOrgPlural })}
            description={t('header.subtitle', { term: subOrgPlural })}
            actions={<CardLink href="/manage-custom-teams">{t('manage')}</CardLink>}
            bodyClassName="flex flex-col gap-4"
        >
            <div className="flex flex-wrap items-center gap-x-4 gap-y-2">
                <Segmented
                    label={t('groupBy.ariaLabel')}
                    options={DIMS.map((d) => ({ value: d.key, label: d.label }))}
                    value={dim}
                    onChange={setDim}
                />
                <div className="flex flex-wrap items-center gap-2">
                    <span className="text-body text-neutral-600">{t('registered')}</span>
                    <Segmented
                        label={t('dateRange.ariaLabel')}
                        options={GEO_RANGES.map((r) => ({ value: r.key, label: r.label }))}
                        value={range}
                        onChange={setRange}
                    />
                    {range === 'custom' && (
                        <>
                            <Input
                                type="date"
                                value={customFrom}
                                max={customTo || undefined}
                                onChange={(e) => setCustomFrom(e.target.value)}
                                aria-label={t('dateRange.fromDate')}
                                className="h-9 w-40"
                            />
                            <span className="text-body text-neutral-600">{t('dateRange.to')}</span>
                            <Input
                                type="date"
                                value={customTo}
                                min={customFrom || undefined}
                                onChange={(e) => setCustomTo(e.target.value)}
                                aria-label={t('dateRange.toDate')}
                                className="h-9 w-40"
                            />
                        </>
                    )}
                </div>
            </div>

            <StatStrip compact>
                {stats.map((s) => (
                    <Stat key={s.label} label={s.label} value={s.value} loading={isLoading} />
                ))}
            </StatStrip>

            {isLoading ? (
                <Skeleton className="h-56 w-full rounded-md" />
            ) : (
                <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
                    {/* State view → India choropleth; City/Pincode → the biggest places */}
                    {dim === 'state' ? (
                        <div className="h-56 w-full">
                            <IndiaStateMap counts={stateCounts} subOrgPlural={subOrgPlural} />
                        </div>
                    ) : (
                        <div>
                            <h3 className="mb-1 text-body font-semibold text-neutral-900">
                                {topLocationsLabels[dim]}
                            </h3>
                            {top.map((g) => (
                                <BarRow key={g.key} label={g.label} value={g.count} max={biggest} />
                            ))}
                        </div>
                    )}

                    <div className="max-h-56 overflow-y-auto">
                        <Table bare>
                            <TableHeader className="bg-neutral-50 shadow-baseline sticky top-0">
                                <TableRow>
                                    <TableHead>
                                        {DIMS.find((d) => d.key === dim)?.label}
                                    </TableHead>
                                    <TableHead className="text-end">{subOrgPlural}</TableHead>
                                    <TableHead className="text-end">
                                        {t('table.active')}
                                    </TableHead>
                                    <TableHead className="text-end">
                                        {t('table.seats')}
                                    </TableHead>
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {groups.map((g) => (
                                    <TableRow key={g.key}>
                                        <TableCell className="text-neutral-900">
                                            <span className="line-clamp-1">{g.label}</span>
                                        </TableCell>
                                        <TableCell className="text-end text-neutral-900">
                                            {nfmt(g.count)}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {nfmt(g.active)}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {g.totalSeats > 0
                                                ? `${nfmt(g.usedSeats)} / ${nfmt(g.totalSeats)}`
                                                : nfmt(g.usedSeats)}
                                        </TableCell>
                                    </TableRow>
                                ))}
                            </TableBody>
                        </Table>
                    </div>
                </div>
            )}
        </SectionCard>
    );
}

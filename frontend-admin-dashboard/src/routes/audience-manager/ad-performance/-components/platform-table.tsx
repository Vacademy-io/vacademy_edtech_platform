/**
 * Platform breakdown: one row per ad platform (Meta, Google, YouTube) with spend, clicks,
 * enquiries, cost per enquiry and admissions. Headers sort (admissions, high to low, by
 * default) and a row expands into its campaigns. A compact report breakdown of at most
 * three rows with nested campaign rows, so it is a plain semantic table rather than the
 * paginated MyTable data grid.
 */
import { Fragment, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { CaretDown, CaretRight, CaretUp } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { cn } from '@/lib/utils';
import { PlatformIcon, platformLabel } from '../../-marketing/platform-meta';
import type {
    AdPerformanceCampaign,
    AdPerformancePlatform,
    AdPerformanceUnattributed,
    AdPlatform,
} from '../../-marketing/types';
import {
    DEFAULT_SORT,
    channelMix,
    compareRows,
    formatCount,
    formatMoney,
    type SortKey,
    type SortState,
} from './ad-performance-utils';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';

/** Campaigns shown before "Show all" in an expanded row. */
const CAMPAIGN_PREVIEW = 8;
/** Channels named in the Google row subtitle. */
const SUBTITLE_CHANNELS = 3;

const NUMERIC_COLUMNS: { key: Exclude<SortKey, 'name'>; labelKey: string }[] = [
    { key: 'spend', labelKey: 'ads.table.spend' },
    { key: 'clicks', labelKey: 'ads.table.clicks' },
    { key: 'enquiries', labelKey: 'ads.table.enquiries' },
    { key: 'cost_per_enquiry', labelKey: 'ads.table.costPerEnquiry' },
    { key: 'admissions', labelKey: 'ads.table.admissions' },
];

function humanise(value: string): string {
    const words = value.toLowerCase().split('_').filter(Boolean);
    const text = words.join(' ');
    return text.charAt(0).toUpperCase() + text.slice(1);
}

function channelLabel(channel: string | null, t: TFunction): string | null {
    if (!channel) return null;
    return t(`ads.channel.${channel}`, { defaultValue: humanise(channel) });
}

function platformSubtitle(
    platform: AdPlatform,
    campaigns: AdPerformanceCampaign[],
    t: TFunction
): string {
    if (platform === 'GOOGLE') {
        const channels = channelMix(campaigns, 'GOOGLE')
            .filter((channel) => channel !== 'VIDEO')
            .slice(0, SUBTITLE_CHANNELS)
            .map((channel) => channelLabel(channel, t))
            .filter(Boolean);
        if (channels.length > 0) return channels.join(' · ');
    }
    return t(`ads.table.subtitle.${platform}`);
}

function SortHeader({
    label,
    sortKey,
    sort,
    onSort,
    align = 'right',
}: {
    label: string;
    sortKey: SortKey;
    sort: SortState;
    onSort: (key: SortKey) => void;
    align?: 'left' | 'right';
}) {
    const active = sort.key === sortKey;
    const SortIcon = sort.direction === 'desc' ? CaretDown : CaretUp;
    return (
        <TableHead
            scope="col"
            aria-sort={active ? (sort.direction === 'desc' ? 'descending' : 'ascending') : 'none'}
            className={cn('whitespace-nowrap', align === 'right' && 'text-end')}
        >
            <button
                type="button"
                onClick={() => onSort(sortKey)}
                className={cn(
                    'inline-flex items-center gap-1 rounded-sm font-medium transition-colors hover:text-neutral-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                    align === 'right' && 'flex-row-reverse',
                    active && 'text-neutral-900'
                )}
            >
                {label}
                {active && <SortIcon size={10} aria-hidden />}
            </button>
        </TableHead>
    );
}

function MetricCells({
    row,
    currency,
    muted = false,
}: {
    row: Pick<
        AdPerformancePlatform,
        'spend' | 'clicks' | 'enquiries' | 'cost_per_enquiry' | 'admissions'
    >;
    currency: string;
    muted?: boolean;
}) {
    const cell = cn('whitespace-nowrap text-end', muted && 'text-neutral-600');
    return (
        <>
            <TableCell className={cell}>{formatMoney(row.spend, currency)}</TableCell>
            <TableCell className={cell}>{formatCount(row.clicks)}</TableCell>
            <TableCell className={cell}>{formatCount(row.enquiries)}</TableCell>
            <TableCell className={cell}>{formatMoney(row.cost_per_enquiry, currency)}</TableCell>
            <TableCell className={cn(cell, !muted && 'font-semibold text-neutral-900')}>
                {formatCount(row.admissions)}
            </TableCell>
        </>
    );
}

function CampaignRows({
    campaigns,
    currency,
    sort,
}: {
    campaigns: AdPerformanceCampaign[];
    currency: string;
    sort: SortState;
}) {
    const { t } = useTranslation('marketingAds');
    const [showAll, setShowAll] = useState(false);
    const nameOf = (c: AdPerformanceCampaign) =>
        c.campaign_name || c.campaign_id || t('ads.table.otherCampaign');
    const sorted = useMemo(
        () =>
            [...campaigns].sort((a, b) => {
                // "Other / not matched" always sits last.
                if (a.campaign_id === null && b.campaign_id !== null) return 1;
                if (b.campaign_id === null && a.campaign_id !== null) return -1;
                return compareRows(a, b, sort, nameOf);
            }),
        // nameOf only reads t, which is already a dependency.
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [campaigns, sort, t]
    );
    const visible = showAll ? sorted : sorted.slice(0, CAMPAIGN_PREVIEW);

    if (campaigns.length === 0) {
        return (
            <TableRow className="bg-neutral-50">
                <TableCell colSpan={6} className="ps-16 text-neutral-600">
                    {t('ads.table.noCampaigns')}
                </TableCell>
            </TableRow>
        );
    }

    return (
        <>
            {visible.map((campaign) => {
                const channel =
                    campaign.platform === 'META' ? null : channelLabel(campaign.channel, t);
                const unmatched = campaign.campaign_id === null;
                return (
                    <TableRow
                        key={`${campaign.platform}-${campaign.campaign_id ?? 'other'}`}
                        className="bg-neutral-50"
                    >
                        <TableCell className="max-w-md ps-16">
                            <div className="flex min-w-0 flex-col">
                                <span
                                    className={cn(
                                        'truncate',
                                        unmatched ? 'text-neutral-600' : 'text-neutral-800'
                                    )}
                                    title={nameOf(campaign)}
                                >
                                    {unmatched ? t('ads.table.otherCampaign') : nameOf(campaign)}
                                </span>
                                {(channel || unmatched) && (
                                    <span className="truncate text-caption text-neutral-600">
                                        {unmatched ? t('ads.table.otherCampaignHint') : channel}
                                    </span>
                                )}
                            </div>
                        </TableCell>
                        <MetricCells row={campaign} currency={currency} muted />
                    </TableRow>
                );
            })}
            {sorted.length > CAMPAIGN_PREVIEW && (
                <TableRow className="bg-neutral-50">
                    <TableCell colSpan={6} className="ps-16">
                        <MyButton
                            type="button"
                            buttonType="text"
                            scale="small"
                            className="-ms-2.5"
                            onClick={() => setShowAll((v) => !v)}
                        >
                            {showAll
                                ? t('ads.table.showFewer')
                                : t('ads.table.showAll', { count: sorted.length })}
                        </MyButton>
                    </TableCell>
                </TableRow>
            )}
        </>
    );
}

export function PlatformTable({
    platforms,
    campaigns,
    unattributed,
    currency,
}: {
    platforms: AdPerformancePlatform[];
    campaigns: AdPerformanceCampaign[];
    unattributed: AdPerformanceUnattributed | null;
    currency: string;
}) {
    const { t } = useTranslation('marketingAds');
    const [sort, setSort] = useState<SortState>(DEFAULT_SORT);
    const [expanded, setExpanded] = useState<Set<AdPlatform>>(new Set());

    const sorted = useMemo(
        () =>
            [...platforms].sort((a, b) =>
                compareRows(a, b, sort, (row) => platformLabel(row.platform, t, 'ads'))
            ),
        [platforms, sort, t]
    );

    const campaignsByPlatform = useMemo(() => {
        const map = new Map<AdPlatform, AdPerformanceCampaign[]>();
        for (const campaign of campaigns) {
            const list = map.get(campaign.platform) ?? [];
            list.push(campaign);
            map.set(campaign.platform, list);
        }
        return map;
    }, [campaigns]);

    const onSort = (key: SortKey) =>
        setSort((current) =>
            current.key === key
                ? { key, direction: current.direction === 'desc' ? 'asc' : 'desc' }
                : { key, direction: key === 'name' ? 'asc' : 'desc' }
        );

    const toggle = (platform: AdPlatform) =>
        setExpanded((current) => {
            const next = new Set(current);
            if (next.has(platform)) next.delete(platform);
            else next.add(platform);
            return next;
        });

    const hasUnattributed =
        !!unattributed && (unattributed.enquiries > 0 || unattributed.admissions > 0);

    return (
        <SectionCard
            title={t('ads.table.title')}
            description={t('ads.table.subtitleHint')}
            footer={
                hasUnattributed &&
                unattributed &&
                t('ads.table.notFromAds', {
                    enquiries: formatCount(unattributed.enquiries),
                    admissions: formatCount(unattributed.admissions),
                })
            }
            flush
        >
            {sorted.length === 0 ? (
                <EmptyState compact title={t('ads.table.empty')} />
            ) : (
                <Table flush className="min-w-max">
                    <TableHeader>
                        <TableRow>
                            <SortHeader
                                label={t('ads.table.account')}
                                sortKey="name"
                                sort={sort}
                                onSort={onSort}
                                align="left"
                            />
                            {NUMERIC_COLUMNS.map((column) => (
                                <SortHeader
                                    key={column.key}
                                    label={t(column.labelKey)}
                                    sortKey={column.key}
                                    sort={sort}
                                    onSort={onSort}
                                />
                            ))}
                        </TableRow>
                    </TableHeader>
                    <TableBody>
                        {sorted.map((row) => {
                            const open = expanded.has(row.platform);
                            const label = platformLabel(row.platform, t, 'ads');
                            return (
                                <Fragment key={row.platform}>
                                    <TableRow
                                        className={cn('cursor-pointer', open && 'bg-neutral-50')}
                                        onClick={() => toggle(row.platform)}
                                    >
                                        <TableCell>
                                            <button
                                                type="button"
                                                aria-expanded={open}
                                                aria-label={t(
                                                    open
                                                        ? 'ads.table.collapseAria'
                                                        : 'ads.table.expandAria',
                                                    { platform: label }
                                                )}
                                                onClick={(event) => {
                                                    event.stopPropagation();
                                                    toggle(row.platform);
                                                }}
                                                className="flex w-full items-center gap-3 rounded-md text-start focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300"
                                            >
                                                <CaretRight
                                                    size={14}
                                                    className={cn(
                                                        'shrink-0 text-neutral-500 transition-transform rtl:-scale-x-100',
                                                        open && 'rotate-90 rtl:scale-x-100'
                                                    )}
                                                />
                                                <PlatformIcon platform={row.platform} />
                                                <span className="flex min-w-0 flex-col">
                                                    <span className="truncate font-medium text-neutral-900">
                                                        {label}
                                                    </span>
                                                    <span className="truncate text-caption text-neutral-600">
                                                        {platformSubtitle(
                                                            row.platform,
                                                            campaigns,
                                                            t
                                                        )}
                                                    </span>
                                                </span>
                                            </button>
                                        </TableCell>
                                        <MetricCells row={row} currency={currency} />
                                    </TableRow>
                                    {open && (
                                        <CampaignRows
                                            campaigns={campaignsByPlatform.get(row.platform) ?? []}
                                            currency={currency}
                                            sort={sort}
                                        />
                                    )}
                                </Fragment>
                            );
                        })}
                    </TableBody>
                </Table>
            )}
        </SectionCard>
    );
}

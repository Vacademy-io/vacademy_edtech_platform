import { useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { Card, CardContent, CardHeader } from '@/components/ui/card';
import { FacebookLeadsDailyFunnel } from './FacebookLeadsDailyFunnel';
import { CenterDistributionCharts } from './CenterDistributionCharts';
import { InfoHint } from './InfoHint';
import { Button } from '@/components/ui/button';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { FacebookLogo, Download, Phone, CheckCircle } from '@phosphor-icons/react';
import { format } from 'date-fns';
import type {
    AudienceLead,
    CampaignListResponse,
    FacebookLeadsBundle,
    LeadJourneyFunnelResponse,
    LeadJourneyRecipient,
} from '@/types/challenge-analytics';
import { useFacebookLeads, useLeadJourneyFunnel } from '../-hooks/useAnalyticsData';
import { Stat, StatStrip, statColumns } from '@/components/design-system/stat-strip';
import { EmptyState } from '@/components/design-system/empty-state';
import { useIsMobile } from '@/hooks/use-mobile';
import { BarRow } from '@/components/design-system/bar-row';
import { Meter } from '@/components/design-system/meter';
import { SectionCard } from '@/components/design-system/section-card';
import { formatDate } from '@/lib/formatters';
import { SearchField } from '@/components/design-system/search-field';
import { Table, TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table';

interface FacebookLeadsProps {
    startDate: string;
    endDate: string;
    /** SOCIAL MEDIA campaigns fetched by the parent (these are the Facebook audiences). */
    campaigns: CampaignListResponse | undefined;
    campaignsLoading: boolean;
    /** Canonical center list (institute's Zoho-form campaigns) so 0-lead centers still show. */
    allCenters?: string[];
    enabled: boolean;
}

const UNSPECIFIED = 'Unspecified';

// ---------- field resolution helpers ----------

/** Resolve a custom-field value by matching fieldName in custom_field_metadata. */
function getCF(lead: AudienceLead, ...fieldNames: string[]): string {
    const meta = lead.custom_field_metadata || {};
    const values = lead.custom_field_values || {};
    for (const name of fieldNames) {
        const lower = name.toLowerCase();
        for (const [id, m] of Object.entries(meta)) {
            if ((m?.fieldName || '').toLowerCase() === lower && values[id]) {
                return values[id] ?? '';
            }
        }
    }
    return '';
}

const leadName = (lead: AudienceLead) =>
    lead.user?.full_name || lead.parent_name || getCF(lead, 'full name', 'parent name', 'name') || '';

const leadPhone = (lead: AudienceLead) =>
    lead.user?.mobile_number ||
    lead.parent_mobile ||
    getCF(lead, 'phone number', 'phone', 'mobile') ||
    '';

const leadCenter = (lead: AudienceLead) => getCF(lead, 'center name', 'center') || '';

/** Digits-only, last 10 — used to match lead mobiles against journey channel ids. */
function phoneKey(raw: string): string {
    const digits = (raw || '').replace(/\D/g, '');
    return digits.length > 10 ? digits.slice(-10) : digits;
}

type LeadStatusKind = 'CONVERTED' | 'OPT_OUT_INACTIVE' | 'OPT_OUT_EXPLICIT' | 'OPTED_OUT' | 'ACTIVE';

function leadStatus(lead: AudienceLead, isOptedOut: boolean): LeadStatusKind {
    if (isOptedOut) {
        if (lead.conversion_status === 'OPT_OUT_INACTIVE') return 'OPT_OUT_INACTIVE';
        if (lead.conversion_status === 'OPT_OUT_EXPLICIT') return 'OPT_OUT_EXPLICIT';
        return 'OPTED_OUT';
    }
    if (lead.conversion_status === 'CONVERTED') return 'CONVERTED';
    return 'ACTIVE';
}

/** Status badge labels — module-scope constants need a builder so they can use `t`. */
function buildStatusLabels(t: TFunction): Record<LeadStatusKind, string> {
    return {
        CONVERTED: t('status.converted'),
        OPT_OUT_INACTIVE: t('status.inactive'),
        OPT_OUT_EXPLICIT: t('status.optedOut'),
        OPTED_OUT: t('status.optedOut'),
        ACTIVE: t('status.active'),
    };
}

const STATUS_CLASS: Record<LeadStatusKind, string> = {
    CONVERTED: 'bg-success-50 text-success-700',
    OPT_OUT_INACTIVE: 'bg-warning-50 text-warning-700',
    OPT_OUT_EXPLICIT: 'bg-danger-50 text-danger-700',
    OPTED_OUT: 'bg-danger-50 text-danger-700',
    ACTIVE: 'bg-neutral-100 text-neutral-700',
};

// ---------- derived row types ----------

interface CenterRow {
    center: string;
    leads: number;
    converted: number;
    optedOut: number;
    messaged: number;
    replied: number;
}

interface ExplorerRow {
    id: string;
    name: string;
    phone: string;
    center: string;
    submittedAt: string | null;
    status: LeadStatusKind;
    daysMessaged: number;
}

export function FacebookLeads({
    startDate,
    endDate,
    campaigns,
    campaignsLoading,
    allCenters,
    enabled,
}: FacebookLeadsProps) {
    const { t, i18n } = useTranslation('challengeAnalyticsFacebookLeads');
    const statusLabels = useMemo(() => buildStatusLabels(t), [t]);
    const centerLabel = (c: string) => (c === UNSPECIFIED ? t('unspecifiedCenter') : c);

    // Facebook audiences = active SOCIAL MEDIA campaigns.
    const fbAudiences = useMemo(
        () =>
            (campaigns?.content || []).filter((c) =>
                (c.campaign_type || '').toUpperCase().includes('SOCIAL')
            ),
        [campaigns]
    );
    const audienceIds = useMemo(() => fbAudiences.map((a) => a.id), [fbAudiences]);

    const { data: bundle, isLoading: leadsLoading } = useFacebookLeads(
        audienceIds,
        startDate,
        endDate,
        enabled
    );
    const { data: funnel, isLoading: funnelLoading } = useLeadJourneyFunnel(
        startDate,
        endDate,
        enabled
    );

    // Filters for the lead explorer
    const [centerFilter, setCenterFilter] = useState('all');
    const [statusFilter, setStatusFilter] = useState('all');
    const [search, setSearch] = useState('');
    const [page, setPage] = useState(0);
    const pageSize = 12;

    // Filter for the message roster
    const [rosterFilter, setRosterFilter] = useState('all');

    const isLoading = campaignsLoading || leadsLoading;

    const active = bundle?.active || [];
    const optedOut = bundle?.optedOut || [];
    const totalLeads = active.length + optedOut.length;

    // Map normalized phone -> journey recipient (for per-lead messaged days)
    const recipientByPhone = useMemo(() => {
        const map = new Map<string, LeadJourneyRecipient>();
        for (const r of funnel?.recipients || []) {
            map.set(phoneKey(r.phone), r);
        }
        return map;
    }, [funnel]);

    // Per-center aggregation
    const centerRows = useMemo<CenterRow[]>(() => {
        const map = new Map<string, CenterRow>();
        const ensure = (center: string) => {
            const key = center || UNSPECIFIED;
            if (!map.has(key)) {
                map.set(key, {
                    center: key,
                    leads: 0,
                    converted: 0,
                    optedOut: 0,
                    messaged: 0,
                    replied: 0,
                });
            }
            return map.get(key)!;
        };
        // Seed every known center so centers with zero Facebook leads still appear.
        for (const c of allCenters || []) {
            if (c) ensure(c);
        }
        for (const lead of active) {
            const row = ensure(leadCenter(lead));
            row.leads++;
            if (lead.conversion_status === 'CONVERTED') row.converted++;
        }
        for (const lead of optedOut) {
            const row = ensure(leadCenter(lead));
            row.leads++;
            row.optedOut++;
        }
        for (const r of funnel?.recipients || []) {
            const row = ensure(r.center || '');
            row.messaged++;
            if (r.replied) row.replied++;
        }
        return Array.from(map.values()).sort(
            (a, b) => b.leads - a.leads || a.center.localeCompare(b.center)
        );
    }, [active, optedOut, funnel, allCenters]);

    const hasOptOuts = optedOut.length > 0;

    const maxCenterLeads = Math.max(...centerRows.map((c) => c.leads), 1);

    // KPI values
    const convertedCount = active.filter((l) => l.conversion_status === 'CONVERTED').length;
    const inactiveCount = optedOut.filter(
        (l) => l.conversion_status === 'OPT_OUT_INACTIVE'
    ).length;
    const explicitCount = optedOut.filter(
        (l) => l.conversion_status === 'OPT_OUT_EXPLICIT'
    ).length;
    const activeCenters = centerRows.filter(
        (c) => c.center !== UNSPECIFIED && c.leads > 0
    ).length;

    // Lead explorer rows
    const explorerRows = useMemo<ExplorerRow[]>(() => {
        const build = (lead: AudienceLead, isOpted: boolean): ExplorerRow => {
            const phone = leadPhone(lead);
            const rec = recipientByPhone.get(phoneKey(phone));
            return {
                id: lead.response_id,
                name: leadName(lead) || t('leadExplorer.anonymous'),
                phone,
                center: leadCenter(lead) || UNSPECIFIED,
                submittedAt: lead.submitted_at_local ?? null,
                status: leadStatus(lead, isOpted),
                daysMessaged: rec?.days_received?.length || 0,
            };
        };
        return [
            ...active.map((l) => build(l, false)),
            ...optedOut.map((l) => build(l, true)),
        ];
    }, [active, optedOut, recipientByPhone, t]);

    const centerOptions = useMemo(
        () => Array.from(new Set(explorerRows.map((r) => r.center))).sort(),
        [explorerRows]
    );

    const filteredRows = useMemo(() => {
        const q = search.trim().toLowerCase();
        return explorerRows.filter((r) => {
            if (centerFilter !== 'all' && r.center !== centerFilter) return false;
            if (statusFilter !== 'all') {
                if (statusFilter === 'OPTED_OUT' && !r.status.startsWith('OPT')) return false;
                if (statusFilter !== 'OPTED_OUT' && r.status !== statusFilter) return false;
            }
            if (q && !(`${r.name} ${r.phone} ${r.center}`.toLowerCase().includes(q))) return false;
            return true;
        });
    }, [explorerRows, centerFilter, statusFilter, search]);

    const pagedRows = filteredRows.slice(page * pageSize, page * pageSize + pageSize);
    const totalPages = Math.max(1, Math.ceil(filteredRows.length / pageSize));

    const exportToCSV = () => {
        const headers = [
            t('csv.name'),
            t('csv.phone'),
            t('csv.center'),
            t('csv.status'),
            t('csv.daysMessaged'),
            t('csv.submitted'),
        ];
        const rows = filteredRows.map((r) => [
            r.name,
            r.phone || t('leadExplorer.notAvailable'),
            centerLabel(r.center),
            statusLabels[r.status],
            String(r.daysMessaged),
            r.submittedAt
                ? new Date(r.submittedAt).toLocaleString(i18n.language)
                : t('leadExplorer.notAvailable'),
        ]);
        const csv = [headers, ...rows].map((line) => line.map((c) => `"${c}"`).join(',')).join('\n');
        const a = document.createElement('a');
        a.href = URL.createObjectURL(new Blob([csv], { type: 'text/csv' }));
        a.download = `facebook_leads_${new Date().toISOString().split('T')[0]}.csv`;
        a.click();
    };

    // KPI cards — the Opted-Out card is omitted entirely until there are opt-outs.
    const kpiCards: Array<{
        label: string;
        value: number;
        sub?: string;
        bad?: boolean;
    }> = [
        { label: t('kpi.totalLeads'), value: totalLeads },
        { label: t('kpi.activeCenters'), value: activeCenters },
        {
            label: t('kpi.messaged'),
            value: funnel?.summary?.unique_recipients ?? 0,
        },
        {
            label: t('kpi.replied'),
            value: funnel?.summary?.replied_recipients ?? 0,
            sub:
                funnel?.summary?.reply_rate != null
                    ? t('kpi.replyRate', { rate: funnel.summary.reply_rate })
                    : undefined,
        },
        ...(hasOptOuts
            ? [
                  {
                      label: t('kpi.optedOut'),
                      value: optedOut.length,
                      sub: t('kpi.optedOutSub', {
                          explicit: explicitCount,
                          inactive: inactiveCount,
                      }), bad: true,
                  },
              ]
            : []),
        { label: t('kpi.converted'), value: convertedCount },
    ];

    // ---------- render ----------

    if (isLoading) {
        return (
            <Card className="shadow-sm">
                <CardHeader>
                    <div className="h-6 w-48 animate-pulse rounded bg-gray-200" />
                </CardHeader>
                <CardContent>
                    <div className="h-72 animate-pulse rounded bg-gray-100" />
                </CardContent>
            </Card>
        );
    }

    if (audienceIds.length === 0) {
        return (
            <SectionCard
                leading={<FacebookLogo className="size-5 text-neutral-700" />}
                title={t('title')}
            >
                    <EmptyState
                        title={t('noCampaign')}
                    />
                </SectionCard>
        );
    }

    const noLeads = totalLeads === 0;

    return (
        <div className="space-y-4">
            {/* KPI summary — opt-out card only appears once there are opt-outs */}
            <StatStrip columns={statColumns(kpiCards.length)} compact>
                {kpiCards.map((c) => (
                    <Stat
                        key={c.label}
                        label={c.label}
                        value={c.value}
                        hint={c.sub}
                        tone={c.bad ? 'danger' : 'neutral'}
                    />
                ))}
            </StatStrip>

            <Tabs defaultValue="centers" className="space-y-4">
                <TabsList variant="line">
                    <TabsTrigger value="centers">
                        {t('tabs.centers')}
                    </TabsTrigger>
                    <TabsTrigger value="messages">
                        {t('tabs.dailyMessages')}
                    </TabsTrigger>
                    <TabsTrigger value="leads">
                        {t('tabs.leads')}
                    </TabsTrigger>
                </TabsList>

                {/* Centers tab */}
                <TabsContent value="centers" className="space-y-4">
            {/* Center distribution charts (bar + donut), like the Zoho centers view */}
            {!noLeads && (
                <CenterDistributionCharts
                    data={centerRows.map((r) => ({
                        name: r.center,
                        users: r.leads,
                        interactions: r.messaged,
                        optedOut: r.optedOut,
                    }))}
                    usersLabel={t('centerTable.leads')}
                    interactionsLabel={t('centerTable.messaged')}
                />
            )}

            {/* Per-center performance */}
            <SectionCard
                leading={<FacebookLogo className="size-5" />}
                title={t('centerTable.title')}
                description={<>{t('centerTable.descriptionPrefix')}{' '}
                    <span className="font-medium text-gray-600">
                        {t('centerTable.shareWord')}
                    </span>{' '}
                    {t('centerTable.descriptionSuffix')}</>}
            >
                    {noLeads ? (
                        <div className="flex flex-col items-center justify-center gap-1 py-10 text-center text-gray-500">
                            <p>{t('centerTable.noLeadsTitle')}</p>
                            <p className="text-xs">{t('centerTable.noLeadsHint')}</p>
                        </div>
                    ) : (
                        <Table flush>
                                <TableHeader>
                                    <TableRow>
                                        <TableHead>
                                            {t('centerTable.center')}
                                        </TableHead>
                                        <TableHead className="text-end">{t('centerTable.leads')}</TableHead>
                                        <TableHead className="hidden md:table-cell">
                                            <span className="flex items-center gap-1">
                                                {t('centerTable.shareOfLeads')}
                                                <InfoHint text={t('centerTable.shareInfoHint')} />
                                            </span>
                                        </TableHead>
                                        <TableHead className="text-end">{t('centerTable.messaged')}</TableHead>
                                        <TableHead className="hidden text-end sm:table-cell">{t('centerTable.replied')}</TableHead>
                                        {hasOptOuts && (
                                            <TableHead className="text-end">{t('centerTable.optOuts')}</TableHead>
                                        )}
                                        <TableHead className="hidden text-end lg:table-cell">{t('centerTable.converted')}</TableHead>
                                    </TableRow>
                                </TableHeader>
                                <TableBody>
                                    {centerRows.map((row) => {
                                        const sharePercent =
                                            totalLeads > 0
                                                ? ((row.leads / totalLeads) * 100).toFixed(1)
                                                : '0';
                                        return (
                                            <TableRow key={row.center}>
                                                <TableCell>
                                                    <span className="font-medium text-gray-800">
                                                        {centerLabel(row.center)}
                                                    </span>
                                                </TableCell>
                                                <TableCell className="text-end font-semibold">
                                                    {row.leads.toLocaleString(i18n.language)}
                                                </TableCell>
                                                <TableCell className="hidden md:table-cell">
                                                    <div className="flex items-center gap-2">
                                                        <div className="w-24">
                                                            <Meter value={row.leads} max={maxCenterLeads} />
                                                        </div>
                                                        <span className="text-caption tabular-nums text-neutral-600">
                                                            {sharePercent}%
                                                        </span>
                                                    </div>
                                                </TableCell>
                                                <TableCell className="text-end font-medium">
                                                    {row.messaged.toLocaleString(i18n.language)}
                                                </TableCell>
                                                <TableCell className="hidden text-end sm:table-cell">
                                                    {row.replied.toLocaleString(i18n.language)}
                                                </TableCell>
                                                {hasOptOuts && (
                                                    <TableCell className="text-end">
                                                        {row.optedOut > 0 ? (
                                                            <span className="font-medium text-danger-600">
                                                                {row.optedOut.toLocaleString(i18n.language)}
                                                            </span>
                                                        ) : (
                                                            <span className="text-neutral-500">0</span>
                                                        )}
                                                    </TableCell>
                                                )}
                                                <TableCell className="hidden text-end font-medium lg:table-cell">
                                                    {row.converted.toLocaleString(i18n.language)}
                                                </TableCell>
                                            </TableRow>
                                        );
                                    })}
                                </TableBody>
                                <TableFooter>
                                    <TableRow>
                                        <TableCell className="font-semibold">
                                            {t('centerTable.total')}
                                        </TableCell>
                                        <TableCell className="text-end font-semibold">
                                            {totalLeads.toLocaleString(i18n.language)}
                                        </TableCell>
                                        <TableCell className="hidden md:table-cell" />
                                        <TableCell className="text-end font-semibold">
                                            {(funnel?.summary?.unique_recipients ?? 0).toLocaleString(
                                                i18n.language
                                            )}
                                        </TableCell>
                                        <TableCell className="hidden text-end font-semibold sm:table-cell">
                                            {(funnel?.summary?.replied_recipients ?? 0).toLocaleString(
                                                i18n.language
                                            )}
                                        </TableCell>
                                        {hasOptOuts && (
                                            <TableCell className="text-end font-semibold">
                                                {optedOut.length.toLocaleString(i18n.language)}
                                            </TableCell>
                                        )}
                                        <TableCell className="hidden text-end font-semibold lg:table-cell">
                                            {convertedCount.toLocaleString(i18n.language)}
                                        </TableCell>
                                    </TableRow>
                                </TableFooter>
                            </Table>
                    )}
                </SectionCard>
                </TabsContent>

                {/* Daily Messages tab */}
                <TabsContent value="messages" className="space-y-4">
                    {/* Overview-style daily charts (Messages by Day + Response Rate Trend) */}
                    <FacebookLeadsDailyFunnel funnel={funnel} loading={funnelLoading} />

                    {/* Daily-message funnel — per-day bars + recipient roster */}
                    <DailyMessageFunnel
                        funnel={funnel}
                        isLoading={funnelLoading}
                        rosterFilter={rosterFilter}
                        onRosterFilterChange={setRosterFilter}
                    />
                </TabsContent>

                {/* Leads tab */}
                <TabsContent value="leads">
            {/* Lead explorer */}
            <SectionCard
                title={t('leadExplorer.title')}
                description={t('leadExplorer.subtitle')}
                actions={filteredRows.length > 0 && (
                    <Button
                        variant="outline"
                        size="sm"
                        onClick={exportToCSV}
                        className="gap-2 self-start"
                    >
                        <Download className="size-4" />
                        {t('leadExplorer.exportCsv')}
                    </Button>
                )}
            >
                    {/* Filters */}
                    <div className="mb-4 flex flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-center">
                        <SearchField
                            placeholder={t('leadExplorer.searchPlaceholder')}
                            value={search}
                            onChange={(e) => {
                                    setSearch(e.target.value);
                                    setPage(0);
                                }}
                        />
                        <Select
                            value={centerFilter}
                            onValueChange={(v) => {
                                setCenterFilter(v);
                                setPage(0);
                            }}
                        >
                            <SelectTrigger aria-label={t('leadExplorer.centerPlaceholder')} className="w-full sm:w-48">
                                <SelectValue placeholder={t('leadExplorer.centerPlaceholder')} />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="all">{t('leadExplorer.allCenters')}</SelectItem>
                                {centerOptions.map((c) => (
                                    <SelectItem key={c} value={c}>
                                        {centerLabel(c)}
                                    </SelectItem>
                                ))}
                            </SelectContent>
                        </Select>
                        <Select
                            value={statusFilter}
                            onValueChange={(v) => {
                                setStatusFilter(v);
                                setPage(0);
                            }}
                        >
                            <SelectTrigger aria-label={t('leadExplorer.statusPlaceholder')} className="w-full sm:w-44">
                                <SelectValue placeholder={t('leadExplorer.statusPlaceholder')} />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="all">{t('leadExplorer.allStatuses')}</SelectItem>
                                <SelectItem value="ACTIVE">{t('status.active')}</SelectItem>
                                <SelectItem value="CONVERTED">{t('status.converted')}</SelectItem>
                                <SelectItem value="OPTED_OUT">{t('status.optedOut')}</SelectItem>
                                <SelectItem value="OPT_OUT_INACTIVE">
                                    {t('status.inactive')}
                                </SelectItem>
                            </SelectContent>
                        </Select>
                        <span className="text-xs text-gray-500 sm:ml-auto">
                            {t('leadExplorer.countSummary', {
                                shown: filteredRows.length,
                                count: totalLeads,
                            })}
                        </span>
                    </div>

                    {filteredRows.length === 0 ? (
                        <div className="flex items-center justify-center py-10 text-center text-gray-500">
                            {t('leadExplorer.noResults')}
                        </div>
                    ) : (
                        <>
                            <Table flush>
                                    <TableHeader>
                                        <TableRow>
                                            <TableHead>
                                                {t('leadExplorer.index')}
                                            </TableHead>
                                            <TableHead>
                                                {t('leadExplorer.lead')}
                                            </TableHead>
                                            <TableHead className="hidden sm:table-cell">
                                                {t('leadExplorer.center')}
                                            </TableHead>
                                            <TableHead>
                                                {t('leadExplorer.status')}
                                            </TableHead>
                                            <TableHead className="hidden text-end md:table-cell">
                                                {t('leadExplorer.daysMessaged')}
                                            </TableHead>
                                            <TableHead className="hidden lg:table-cell">
                                                {t('leadExplorer.submitted')}
                                            </TableHead>
                                        </TableRow>
                                    </TableHeader>
                                    <TableBody>
                                        {pagedRows.map((row, index) => (
                                            <TableRow key={row.id}>
                                                <TableCell className="text-neutral-600">
                                                    {page * pageSize + index + 1}
                                                </TableCell>
                                                <TableCell>
                                                    <p className="font-medium text-gray-800">
                                                        {row.name}
                                                    </p>
                                                    {row.phone && (
                                                        <span className="flex items-center gap-1 text-xs text-gray-500">
                                                            <Phone className="size-3" />
                                                            {row.phone}
                                                        </span>
                                                    )}
                                                </TableCell>
                                                <TableCell className="hidden text-neutral-600 sm:table-cell">
                                                    {centerLabel(row.center)}
                                                </TableCell>
                                                <TableCell>
                                                    <span
                                                        className={`inline-flex rounded-full px-2 py-0.5 text-caption font-medium ${STATUS_CLASS[row.status]}`}
                                                    >
                                                        {statusLabels[row.status]}
                                                    </span>
                                                </TableCell>
                                                <TableCell className="hidden text-end md:table-cell">
                                                    {row.daysMessaged > 0 ? (
                                                        <span className="inline-flex items-center gap-1 rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700">
                                                            {row.daysMessaged}
                                                        </span>
                                                    ) : (
                                                        <span className="text-neutral-500">0</span>
                                                    )}
                                                </TableCell>
                                                <TableCell className="hidden text-caption text-neutral-600 lg:table-cell">
                                                    {row.submittedAt
                                                        ? format(
                                                              new Date(row.submittedAt),
                                                              'MMM dd, yyyy'
                                                          )
                                                        : t('leadExplorer.notAvailable')}
                                                </TableCell>
                                            </TableRow>
                                        ))}
                                    </TableBody>
                                </Table>
                            {totalPages > 1 && (
                                <div className="mt-4 flex items-center justify-between">
                                    <span className="text-sm text-gray-500">
                                        {t('leadExplorer.page', {
                                            page: page + 1,
                                            total: totalPages,
                                        })}
                                    </span>
                                    <div className="flex gap-2">
                                        <Button
                                            variant="outline"
                                            size="sm"
                                            onClick={() => setPage((p) => Math.max(0, p - 1))}
                                            disabled={page === 0}
                                        >
                                            {t('leadExplorer.previous')}
                                        </Button>
                                        <Button
                                            variant="outline"
                                            size="sm"
                                            onClick={() =>
                                                setPage((p) => Math.min(totalPages - 1, p + 1))
                                            }
                                            disabled={page >= totalPages - 1}
                                        >
                                            {t('leadExplorer.next')}
                                        </Button>
                                    </div>
                                </div>
                            )}
                        </>
                    )}
                </SectionCard>
                </TabsContent>
            </Tabs>
        </div>
    );
}

// ---------- daily-message funnel ----------

interface DailyMessageFunnelProps {
    funnel: LeadJourneyFunnelResponse | undefined;
    isLoading: boolean;
    rosterFilter: string;
    onRosterFilterChange: (v: string) => void;
}

function DailyMessageFunnel({
    funnel,
    isLoading,
    rosterFilter,
    onRosterFilterChange,
}: DailyMessageFunnelProps) {
    const { t } = useTranslation('challengeAnalyticsFacebookLeads');
    const isMobile = useIsMobile();
    const days = funnel?.days || [];
    const recipients = funnel?.recipients || [];
    const maxSends = Math.max(...days.map((d) => d.total_sends), 1);

    const filteredRoster = recipients.filter((r) => {
        if (rosterFilter === 'replied') return r.replied;
        if (rosterFilter === 'silent') return !r.replied;
        return true;
    });

    return (
        <SectionCard
            title={t('dailyFunnel.title')}
            description={t('dailyFunnel.subtitle')}
        >
                {isLoading ? (
                    <div className="h-40 animate-pulse rounded bg-gray-100" />
                ) : days.length === 0 ? (
                    <div className="flex items-center justify-center py-10 text-center text-gray-500">
                        {t('dailyFunnel.empty')}
                    </div>
                ) : (
                    <div className="space-y-5">
                        <div>
                            {days.map((d) => (
                                <BarRow
                                    key={d.day_number}
                                    label={t('dailyFunnel.day', { n: d.day_number })}
                                    value={d.total_sends}
                                    max={maxSends}
                                    stacked={isMobile}
                                    hint={`${t('dailyFunnel.peopleCount', {
                                        count: d.unique_recipients,
                                    })} · ${t('dailyFunnel.replyRatePercent', { rate: d.reply_rate })}`}
                                />
                            ))}
                        </div>

                        {/* recipient roster */}
                        <div>
                            <div className="mb-2 flex items-center justify-between">
                                <h4 className="text-body font-semibold text-neutral-900">
                                    {t('dailyFunnel.whoReceivedMessages')}
                                </h4>
                                <Select value={rosterFilter} onValueChange={onRosterFilterChange}>
                                    <SelectTrigger aria-label={t('dailyFunnel.filterPlaceholder')} className="w-40">
                                        <SelectValue placeholder={t('dailyFunnel.filterPlaceholder')} />
                                    </SelectTrigger>
                                    <SelectContent>
                                        <SelectItem value="all">
                                            {t('dailyFunnel.rosterAll')}
                                        </SelectItem>
                                        <SelectItem value="replied">
                                            {t('dailyFunnel.rosterReplied')}
                                        </SelectItem>
                                        <SelectItem value="silent">
                                            {t('dailyFunnel.rosterSilent')}
                                        </SelectItem>
                                    </SelectContent>
                                </Select>
                            </div>
                            <div className="max-h-96 overflow-y-auto rounded-xl border border-neutral-200">
                                <Table bare>
                                    <TableHeader className="sticky top-0 shadow-baseline">
                                        <TableRow>
                                            <TableHead>
                                                {t('dailyFunnel.phone')}
                                            </TableHead>
                                            <TableHead className="hidden sm:table-cell">
                                                {t('dailyFunnel.center')}
                                            </TableHead>
                                            <TableHead>
                                                {t('dailyFunnel.daysReceived')}
                                            </TableHead>
                                            <TableHead className="hidden md:table-cell">
                                                {t('dailyFunnel.lastSent')}
                                            </TableHead>
                                            <TableHead className="text-center">
                                                {t('dailyFunnel.replied')}
                                            </TableHead>
                                        </TableRow>
                                    </TableHeader>
                                    <TableBody>
                                        {filteredRoster.map((r) => (
                                            <TableRow key={r.phone}>
                                                <TableCell className="font-medium">
                                                    {r.phone}
                                                </TableCell>
                                                <TableCell className="hidden text-neutral-600 sm:table-cell">
                                                    {r.center || '—'}
                                                </TableCell>
                                                <TableCell>
                                                    <span className="tabular-nums">{r.days_received.join(', ')}</span>
                                                </TableCell>
                                                <TableCell className="hidden text-caption text-neutral-600 md:table-cell">
                                                    {r.last_sent_at
                                                        ? formatDate(r.last_sent_at, { year: undefined })
                                                        : '—'}
                                                </TableCell>
                                                <TableCell className="text-center">
                                                    {r.replied ? (
                                                        <CheckCircle
                                                            className="mx-auto size-4 text-success-600"
                                                            weight="fill"
                                                            aria-label={t('dailyFunnel.rosterReplied')}
                                                        />
                                                    ) : (
                                                        <span className="text-neutral-500">—</span>
                                                    )}
                                                </TableCell>
                                            </TableRow>
                                        ))}
                                    </TableBody>
                                </Table>
                            </div>
                            {funnel?.recipients_truncated && (
                                <p className="mt-2 text-caption text-neutral-600">{t('dailyFunnel.truncatedWarning')}</p>
                            )}
                        </div>
                    </div>
                )}
            </SectionCard>
    );
}

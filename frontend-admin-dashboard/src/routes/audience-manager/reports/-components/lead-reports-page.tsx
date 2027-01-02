/**
 * Reports Center — the tabbed analytics hub for /audience-manager/reports.
 *
 * Layout (top to bottom):
 *   1. Page header — title + subtitle + refresh.
 *   2. SHARED FILTER BAR — date range (presets + from/to), team scope
 *      (TeamPicker, hides for callers outside the leads team) and counsellor
 *      scope (workbench roster, hides when the roster isn't visible to the
 *      caller). The applied filter set feeds EVERY tab via props.
 *   3. Tabs — Overview | Sources | Funnel | Dispositions | Calling | Activity |
 *      Follow-ups | Counsellors | Manager.
 *      The active tab lives in the URL (?tab=sources) via the route's
 *      validateSearch, so reloads/deep-links restore the same report.
 *
 * The Calling tab is lazy-imported from -components/calling/CallingTab (built
 * independently — exact path/signature is an inter-agent contract).
 *
 * Every tab is read-only; this page never writes anything.
 */
import { LABEL_KEY, ReportsRail } from './ReportsRail';
import { DatePickerButton } from '@/components/shared/crm-enhance/date-picker-button';
import { ReportScope } from './ReportScope';
import { lazy, Suspense, useEffect, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate, useSearch } from '@tanstack/react-router';
import { ArrowsClockwise } from '@phosphor-icons/react';
import { Button } from '@/components/ui/button';
import { Tabs, TabsContent } from '@/components/ui/tabs';
import { cn } from '@/lib/utils';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { CentreFilterSelect } from '@/components/common/centre-filter-select';
import type { SelectOption } from '@/components/design-system/SelectChips';
import { useInstituteCentres } from '@/routes/financial-management/manage-finances/-hooks/useInstituteCentres';
import { TeamPicker } from '@/components/shared/crm/TeamPicker';
import { handleFetchCampaignsList } from '@/routes/audience-manager/list/-services/get-campaigns-list';
import type { ReportTab } from '../index';
import { OverviewTab } from './overview-tab';
import { CentresTab } from './centres-tab';
import { SourcesTab } from './sources-tab';
import { UtmTab } from './utm-tab';
import { FunnelTab } from './funnel-tab';
import { DispositionsTab } from './dispositions-tab';
import { ManagerTab } from './manager-tab';
import { ActivityTab } from './activity-tab';
import { FollowupsTab } from './followups-tab';
import { CounsellorsTab } from './counsellors-tab';
import { ConversionsTab } from './conversions-tab';
import { RevenueTab } from './revenue-tab';
import { AdmissionsTab } from './admissions-tab';
import { CohortTab } from './cohort-tab';
import { ForecastTab } from './forecast-tab';
import { CustomReportTab } from './custom-report-tab';
import { ReportTabSkeleton, type ReportTabProps } from './report-shared';
import { ReportLeadSheetProvider } from './report-lead-sheet';
import { useCallIntelligenceEnabled } from '@/components/shared/leads';
import { ErrorState } from '@/components/design-system/empty-state';
import { PageHeader } from '@/components/design-system/page-header';
import { Segmented } from '@/components/design-system/segmented';
import { FilterSelect } from '@/components/design-system/filter-select';
import { CounsellorScopePicker } from '@/components/shared/crm/CounsellorScopePicker';

// Inter-agent contract: the Calling tab module lives at exactly this path and
// default-exports CallingTab(props: ReportTabProps). Built by a sibling agent.
const CallingTab = lazy(() => import('./calling/CallingTab'));
const LeadCallsTab = lazy(() => import('./calling/LeadCallsTab'));
const CrmIntelligenceReportTab = lazy(() => import('./crm-intelligence-report-tab'));

// ── Date helpers ───────────────────────────────────────────────────────

const DEFAULT_DAYS = 30;
const toDateInput = (d: Date) => {
    const y = d.getFullYear();
    const m = String(d.getMonth() + 1).padStart(2, '0');
    const day = String(d.getDate()).padStart(2, '0');
    return `${y}-${m}-${day}`;
};
const computeRange = (days: number) => {
    const now = new Date();
    const start = new Date(now);
    start.setDate(start.getDate() - (days - 1));
    return { from: toDateInput(start), to: toDateInput(now) };
};

/** Quick presets — last N days (inclusive of today). Display label is built at
 *  render time via t('filters.presetLabel', { days }). */
const PRESETS = [
    { key: '7', days: 7 },
    { key: '30', days: 30 },
    { key: '90', days: 90 },
] as const;

// Tabs whose queries join audience_response and therefore filter cleanly by
// campaign. The campaign picker only appears on these; the others (Calling,
// CRM Intelligence, Revenue, Cohort, Forecast, Builder) build on call/payment
// data with no clean campaign link, so a picker there would mislead.
const CAMPAIGN_FILTERABLE_TABS = new Set<string>([
    'overview',
    'centres',
    'sources',
    'lead-calls',
    'funnel',
    'dispositions',
    'activity',
    'followups',
    'counsellors',
    'manager',
]);

// Tabs whose reports can tell which centre a lead or an admission belongs to.
const CENTRE_FILTERABLE_TABS = new Set<string>(['overview', 'centres', 'sources', 'admissions']);

// ── Main page ──────────────────────────────────────────────────────────

export function LeadReportsPage() {
    const { t } = useTranslation('audienceManagerLeadReportsPage');
    const setNavHeading = useNavHeadingStore((s) => s.setNavHeading);
    useEffect(() => {
        setNavHeading(t('header.navTitle'));
    }, [setNavHeading, t]);

    const { instituteDetails } = useInstituteDetailsStore();
    const instituteId = instituteDetails?.id ?? '';
    const navigate = useNavigate();
    const queryClient = useQueryClient();

    // Active tab from the URL (?tab=…); 'overview' when absent.
    const search = useSearch({ from: '/audience-manager/reports/' });
    const activeTab: ReportTab = search.tab ?? 'overview';
    const setActiveTab = (tab: string) =>
        navigate({
            to: '/audience-manager/reports',
            search: { tab: tab === 'overview' ? undefined : (tab as ReportTab) },
            replace: true,
        });

    // ── Shared filters ─────────────────────────────────────────────────
    const defaults = useMemo(() => computeRange(DEFAULT_DAYS), []);
    const [fromDate, setFromDate] = useState(defaults.from);
    const [toDate, setToDate] = useState(defaults.to);
    const [applied, setApplied] = useState(defaults);
    const [teamId, setTeamId] = useState<string | undefined>(undefined);
    const [counsellorUserId, setCounsellorUserId] = useState<string | undefined>(undefined);
    // Name of a counsellor picked by drilling from a report row — lets the picker show it
    // even when that person is not in the caller's roster list.
    const [counsellorName, setCounsellorName] = useState<string | undefined>(undefined);
    const pageTopRef = useRef<HTMLDivElement>(null);
    const [audienceId, setAudienceId] = useState<string | undefined>(undefined);

    const [pickedCentres, setPickedCentres] = useState<SelectOption[]>([]);
    const { hasCentres, centreTerm } = useInstituteCentres();

    const activePreset = PRESETS.find((p) => {
        const r = computeRange(p.days);
        return applied.from === r.from && applied.to === r.to;
    })?.key;

    const applyPreset = (days: number) => {
        const r = computeRange(days);
        setFromDate(r.from);
        setToDate(r.to);
        setApplied(r);
    };
    const apply = () => setApplied({ from: fromDate, to: toDate });
    const reset = () => {
        setFromDate(defaults.from);
        setToDate(defaults.to);
        setApplied(defaults);
        setTeamId(undefined);
        setCounsellorUserId(undefined);
        setCounsellorName(undefined);
        setAudienceId(undefined);
        setPickedCentres([]);
    };

    const isNarrowed =
        fromDate !== defaults.from ||
        toDate !== defaults.to ||
        applied.from !== defaults.from ||
        applied.to !== defaults.to ||
        !!teamId ||
        !!counsellorUserId ||
        !!audienceId ||
        pickedCentres.length > 0;

    // Team change invalidates the counsellor choice — the selected counsellor
    // may not belong to the new team's roster.
    const handleTeamChange = (next: string | undefined) => {
        setTeamId(next);
        setCounsellorUserId(undefined);
        setCounsellorName(undefined);
    };

    const [isRefreshing, setIsRefreshing] = useState(false);
    const refresh = async () => {
        setIsRefreshing(true);
        try {
            // Every report query key starts with one of these prefixes.
            await queryClient.invalidateQueries({
                predicate: (q) => {
                    const k = q.queryKey[0];
                    return (
                        typeof k === 'string' &&
                        (k.startsWith('crm-reports') ||
                            k === 'lead-report-summary' ||
                            k === 'counselor-performance')
                    );
                },
            });
        } finally {
            setIsRefreshing(false);
        }
    };

    // Only forward the campaign scope to tabs that can filter by it — keeps the
    // excluded tabs' query keys stable when a campaign is selected elsewhere.
    const campaignApplies = CAMPAIGN_FILTERABLE_TABS.has(activeTab);
    const centreApplies = hasCentres && CENTRE_FILTERABLE_TABS.has(activeTab);
    const centreFiltered = centreApplies && pickedCentres.length > 0;
    // Drill from a report row to one counsellor. The team filter is cleared so a team
    // that counsellor is not in cannot zero the numbers; the page scrolls back up so the
    // filter bar shows who is selected.
    const handleCounsellorFilter = (userId: string | undefined, name?: string, tab?: string) => {
        setTeamId(undefined);
        setCounsellorUserId(userId);
        setCounsellorName(userId ? name : undefined);
        if (tab && tab !== activeTab) setActiveTab(tab);
        pageTopRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' });
    };

    const tabProps: ReportTabProps = {
        instituteId,
        fromDate: applied.from,
        toDate: applied.to,
        teamId,
        counsellorUserId,
        audienceId: campaignApplies ? audienceId : undefined,
        subOrgIds: centreFiltered ? pickedCentres.map((c) => c.value) : undefined,
        onCounsellorFilter: handleCounsellorFilter,
    };

    // The CRM Intelligence report tab only exists when the feature is on.
    const callIntelligenceEnabled = useCallIntelligenceEnabled();

    return (
        <div ref={pageTopRef} className="flex min-h-full flex-col gap-5">
            <PageHeader
                title={t('header.title')}
                description={t(`descriptions.${LABEL_KEY[activeTab] ?? 'overview'}`, {
                    centre: centreTerm.toLowerCase(),
                })}
                actions={
                    <Button
                        onClick={refresh}
                        variant="outline"
                        disabled={!instituteId || isRefreshing}
                    >
                        <ArrowsClockwise size={16} className={cn(isRefreshing && 'animate-spin')} />
                        {t('header.refresh')}
                    </Button>
                }
            />

            {/* Which report */}
            <ReportsRail
                active={activeTab}
                onSelect={setActiveTab}
                showIntelligence={!!callIntelligenceEnabled}
                centreTerm={hasCentres ? centreTerm : undefined}
            />

            {/* Shared filters — feed every tab. Dates on the left, scope on the right. */}
            <div className="flex flex-col gap-2.5">
                <div className="flex flex-wrap items-center justify-between gap-x-6 gap-y-2">
                    <div className="flex flex-wrap items-center gap-2">
                        <Segmented
                            value={activePreset ?? ''}
                            onChange={(key) => {
                                const preset = PRESETS.find((p) => p.key === key);
                                if (preset) applyPreset(preset.days);
                            }}
                            options={PRESETS.map((p) => ({
                                value: p.key as string,
                                label: t('filters.presetLabel', { days: p.days }),
                            }))}
                        />
                        <DatePickerButton
                            label={t('filters.from')}
                            value={fromDate}
                            onChange={setFromDate}
                            max={toDate || undefined}
                        />
                        <DatePickerButton
                            label={t('filters.to')}
                            value={toDate}
                            onChange={setToDate}
                            min={fromDate || undefined}
                        />
                        {(fromDate !== applied.from || toDate !== applied.to) && (
                            <Button onClick={apply} disabled={!instituteId}>
                                {t('filters.apply')}
                            </Button>
                        )}
                        {isNarrowed && (
                            <Button onClick={reset} variant="ghost">
                                {t('filters.reset')}
                            </Button>
                        )}
                    </div>
                    <div className="flex flex-wrap items-center gap-2">
                        {centreApplies && (
                            <CentreFilterSelect
                                selected={pickedCentres}
                                onChange={setPickedCentres}
                                className="w-48"
                            />
                        )}
                        {campaignApplies && (
                            <CampaignScopePicker
                                instituteId={instituteId}
                                value={audienceId}
                                onChange={setAudienceId}
                            />
                        )}
                        <TeamPicker
                            instituteId={instituteId}
                            value={teamId}
                            onChange={handleTeamChange}
                        />
                        <CounsellorScopePicker
                            instituteId={instituteId}
                            value={counsellorUserId}
                            selectedName={counsellorName}
                            onChange={(next) => {
                                setCounsellorUserId(next);
                                setCounsellorName(undefined);
                            }}
                        />
                    </div>
                </div>
                <ReportScope
                    tab={activeTab}
                    listApplies={campaignApplies}
                    centre={hasCentres ? { label: centreTerm, applies: centreApplies } : undefined}
                />
                {centreFiltered && (
                    <p className="text-caption text-neutral-600">
                        {t('filters.centreListsNote', { centre: centreTerm.toLowerCase() })}
                    </p>
                )}
            </div>

            {!instituteId && <ErrorState title={t('filters.noInstitute')} />}

            {/* Student names in report lists open the lead side sheet. */}
            <ReportLeadSheetProvider>
                <Tabs value={activeTab} onValueChange={setActiveTab} className="min-w-0">
                    <TabsContent value="overview">
                        <OverviewTab {...tabProps} />
                    </TabsContent>
                    <TabsContent value="centres">
                        <CentresTab {...tabProps} />
                    </TabsContent>
                    <TabsContent value="sources">
                        <SourcesTab {...tabProps} />
                    </TabsContent>
                    <TabsContent value="utm">
                        <UtmTab {...tabProps} />
                    </TabsContent>
                    <TabsContent value="calling">
                        <Suspense fallback={<ReportTabSkeleton />}>
                            <CallingTab {...tabProps} />
                        </Suspense>
                    </TabsContent>
                    <TabsContent value="lead-calls">
                        <Suspense fallback={<ReportTabSkeleton />}>
                            <LeadCallsTab {...tabProps} />
                        </Suspense>
                    </TabsContent>
                    {callIntelligenceEnabled && (
                        <TabsContent value="call-intelligence">
                            <Suspense fallback={<ReportTabSkeleton />}>
                                <CrmIntelligenceReportTab {...tabProps} />
                            </Suspense>
                        </TabsContent>
                    )}
                    <TabsContent value="funnel">
                        <FunnelTab {...tabProps} />
                    </TabsContent>
                    <TabsContent value="dispositions">
                        <DispositionsTab {...tabProps} />
                    </TabsContent>
                    <TabsContent value="activity">
                        <ActivityTab {...tabProps} />
                    </TabsContent>
                    <TabsContent value="followups">
                        <FollowupsTab {...tabProps} />
                    </TabsContent>
                    <TabsContent value="counsellors">
                        <CounsellorsTab {...tabProps} />
                    </TabsContent>
                    <TabsContent value="conversions">
                        <ConversionsTab {...tabProps} />
                    </TabsContent>
                    <TabsContent value="manager">
                        <ManagerTab {...tabProps} />
                    </TabsContent>
                    <TabsContent value="revenue">
                        <RevenueTab {...tabProps} />
                    </TabsContent>
                    <TabsContent value="admissions">
                        <AdmissionsTab {...tabProps} />
                    </TabsContent>
                    <TabsContent value="cohort">
                        <CohortTab {...tabProps} />
                    </TabsContent>
                    <TabsContent value="forecast">
                        <ForecastTab {...tabProps} />
                    </TabsContent>
                    <TabsContent value="custom">
                        <CustomReportTab {...tabProps} />
                    </TabsContent>
                </Tabs>
            </ReportLeadSheetProvider>
        </div>
    );
}

// ── Campaign (audience) scope picker ───────────────────────────────────

/**
 * Campaign filter for the shared bar. Options come from the institute's audience
 * (campaign) list — the same source the Recent Leads / Lead List pages use.
 * Scopes every campaign-filterable tab to a single campaign; "All campaigns"
 * clears it. Rendered only on tabs whose queries can honour it (see
 * CAMPAIGN_FILTERABLE_TABS).
 */
function CampaignScopePicker({
    instituteId,
    value,
    onChange,
}: {
    instituteId: string;
    value: string | undefined;
    onChange: (audienceId: string | undefined) => void;
}) {
    const { t } = useTranslation('audienceManagerLeadReportsPage');
    const campaignsQuery = useQuery({
        ...handleFetchCampaignsList({ institute_id: instituteId, page: 0, size: 200 }),
        enabled: !!instituteId,
        staleTime: 60 * 1000,
    });

    const options = useMemo(
        () =>
            (campaignsQuery.data?.content ?? [])
                .map((c) => ({
                    id: c.id || c.campaign_id || c.audience_id || '',
                    name: c.campaign_name || t('campaignPicker.untitledCampaign'),
                }))
                .filter((o) => o.id !== ''),
        [campaignsQuery.data, t]
    );

    return (
        <FilterSelect
            label={t('campaignPicker.allCampaigns')}
            ariaLabel={t('campaignPicker.ariaLabel')}
            value={value ?? ''}
            onChange={(next) => onChange(next || undefined)}
            options={options.map((o) => ({ value: o.id, label: o.name }))}
        />
    );
}

/**
 * Call Log — a standalone CRM page (sidebar: Leads → Call Log), NOT a Reports
 * tab. The operational, row-level call list across AI + human, inbound +
 * outbound, every provider.
 *
 * Owns its own chrome + filter bar (date range / team / counsellor) — the same
 * shared-filter idiom as the Reports Center shell — and feeds the applied window
 * to {@link CallLogTab}, which renders the KPIs, worklist chips, table and
 * disposition flow.
 */
import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQueryClient } from '@tanstack/react-query';
import { ArrowsClockwise } from '@phosphor-icons/react';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { cn } from '@/lib/utils';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { TeamPicker } from '@/components/shared/crm/TeamPicker';
import CallLogTab from './CallLogTab';
import { PlaceCallDialog } from './PlaceCallDialog';
import { SettingsQuickAccessButton } from '@/components/settings/quick-access/SettingsQuickAccessButton';
import { SettingsTabs } from '@/routes/settings/-constants/terms';
import CallIntelligenceTab from '../../reports/-components/call-intelligence-tab';
import { useCallIntelligenceEnabled, TeamCoachingSection } from '@/components/shared/leads';
import { PageHeader } from '@/components/design-system/page-header';
import { Segmented } from '@/components/design-system/segmented';
import { ErrorState } from '@/components/design-system/empty-state';
import { DatePickerButton } from '@/components/shared/crm-enhance/date-picker-button';
import { CounsellorScopePicker } from '@/components/shared/crm/CounsellorScopePicker';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';

// ── Date helpers (mirror the Reports shell) ────────────────────────────────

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

const PRESETS = [
    { key: '7', days: 7 },
    { key: '30', days: 30 },
    { key: '90', days: 90 },
] as const;

/** Wall-clock presets ("last 1 hour"): an instant window the server honours over dates. */
const HOUR_PRESETS = [1, 3, 6, 24] as const;

interface AppliedRange {
    from: string;
    to: string;
    /** Set for hour presets; absent for day presets / manual dates. */
    fromTs?: number;
    toTs?: number;
    hours?: number;
}
const hourRange = (hours: number): AppliedRange => {
    const now = new Date();
    const start = new Date(now.getTime() - hours * 3600 * 1000);
    return { from: toDateInput(start), to: toDateInput(now), fromTs: start.getTime(), hours };
};

// ── Page ───────────────────────────────────────────────────────────────────

export function CallLogPage() {
    const { t } = useTranslation('audienceManagerCallLogPage');
    const setNavHeading = useNavHeadingStore((s) => s.setNavHeading);
    useEffect(() => {
        setNavHeading(t('header.navTitle'));
    }, [setNavHeading, t]);

    const { instituteDetails } = useInstituteDetailsStore();
    const instituteId = instituteDetails?.id ?? '';
    const queryClient = useQueryClient();
    // Call Intelligence analytics show here only when the institute has the feature on.
    const callIntelligenceEnabled = useCallIntelligenceEnabled();

    const defaults = useMemo(() => computeRange(DEFAULT_DAYS), []);
    const [fromDate, setFromDate] = useState(defaults.from);
    const [toDate, setToDate] = useState(defaults.to);
    const [applied, setApplied] = useState<AppliedRange>(defaults);
    const [customHours, setCustomHours] = useState('');
    const [teamId, setTeamId] = useState<string | undefined>(undefined);
    const [counsellorUserId, setCounsellorUserId] = useState<string | undefined>(undefined);

    const activePreset = applied.hours
        ? undefined
        : PRESETS.find((p) => {
              const r = computeRange(p.days);
              return applied.from === r.from && applied.to === r.to;
          })?.key;
    const activeHours = applied.hours;

    const applyPreset = (days: number) => {
        const r = computeRange(days);
        setFromDate(r.from);
        setToDate(r.to);
        setApplied(r);
    };
    const applyHours = (hours: number) => {
        if (!Number.isFinite(hours) || hours <= 0) return;
        const r = hourRange(Math.min(hours, 24 * 90));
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
    };
    const isNarrowed =
        applied.from !== defaults.from ||
        applied.to !== defaults.to ||
        fromDate !== defaults.from ||
        toDate !== defaults.to ||
        !!activeHours ||
        !!teamId ||
        !!counsellorUserId;
    const handleTeamChange = (next: string | undefined) => {
        setTeamId(next);
        setCounsellorUserId(undefined);
    };

    const [isRefreshing, setIsRefreshing] = useState(false);
    const { t: tPages } = useTranslation('crmPages');
    const [logTab, setLogTab] = useState<'calls' | 'intel'>('calls');
    const tabbed = !!callIntelligenceEnabled;
    const refresh = async () => {
        setIsRefreshing(true);
        try {
            // 'crm-call-' rather than 'crm-call-log-': the disposition vocabulary
            // ('crm-call-disposition-*') is cached for 5 minutes and is now sourced
            // from AI Calling settings + the AI-agent registry, so adding a custom
            // outcome over in Settings must be one Refresh away from showing up in
            // the filter — not a five-minute wait. Every 'crm-call-' key belongs to
            // this page.
            await queryClient.invalidateQueries({
                predicate: (q) =>
                    typeof q.queryKey[0] === 'string' &&
                    (q.queryKey[0] as string).startsWith('crm-call-'),
            });
        } finally {
            setIsRefreshing(false);
        }
    };

    return (
        <div className="flex min-h-full flex-col gap-6">
            <PageHeader
                title={t('header.title')}
                description={t('header.subtitle')}
                actions={
                    <>
                        <SettingsQuickAccessButton
                            settingsKey={SettingsTabs.Telephony}
                            label={t('header.callingSettings')}
                        />
                        <Button
                            onClick={refresh}
                            variant="outline"
                            disabled={!instituteId || isRefreshing}
                        >
                            <ArrowsClockwise size={16} className={cn(isRefreshing && 'animate-spin')} />
                            {t('header.refresh')}
                        </Button>
                        <PlaceCallDialog />
                    </>
                }
            />

            {/* Period on the left, whose calls on the right; both feed every block below. */}
            <div className="flex flex-wrap items-center justify-between gap-x-6 gap-y-2">
                <div className="flex flex-wrap items-center gap-2">
                    <Segmented
                        value={activeHours ? `h${activeHours}` : activePreset ? `d${activePreset}` : ''}
                        onChange={(key) => {
                            const n = Number(key.slice(1));
                            if (key.startsWith('h')) applyHours(n);
                            else applyPreset(n);
                        }}
                        options={[
                            ...HOUR_PRESETS.map((h) => ({
                                value: `h${h}`,
                                label: t('filters.presetHours', { hours: h }),
                            })),
                            ...PRESETS.map((preset) => ({
                                value: `d${preset.key}`,
                                label: t('filters.presetLabel', { days: preset.days }),
                            })),
                        ]}
                    />
                    <Input
                        type="number"
                        min={1}
                        max={2160}
                        value={customHours}
                        onChange={(e) => setCustomHours(e.target.value)}
                        onKeyDown={(e) => {
                            if (e.key === 'Enter') applyHours(Number(customHours));
                        }}
                        onBlur={() => customHours && applyHours(Number(customHours))}
                        placeholder={t('filters.customHoursPlaceholder')}
                        aria-label={t('filters.customHoursLabel')}
                        className={cn(
                            'w-28',
                            activeHours &&
                                !HOUR_PRESETS.includes(activeHours as 1 | 3 | 6 | 24) &&
                                'border-primary-300 bg-primary-50'
                        )}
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
                    {(!!applied.hours ||
                        fromDate !== applied.from ||
                        toDate !== applied.to) && (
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
                    <TeamPicker
                        instituteId={instituteId}
                        value={teamId}
                        onChange={handleTeamChange}
                    />
                    <CounsellorScopePicker
                        instituteId={instituteId}
                        value={counsellorUserId}
                        onChange={setCounsellorUserId}
                    />
                </div>
            </div>

            {/* Calls and Call Intelligence as tabs instead of stacked. */}
            {tabbed && (
                <Tabs value={logTab} onValueChange={(v) => setLogTab(v as 'calls' | 'intel')}>
                    <TabsList variant="line">
                        {(['calls', 'intel'] as const).map((k) => (
                            <TabsTrigger key={k} value={k}>
                                {tPages(`callLog.tabs.${k}`)}
                            </TabsTrigger>
                        ))}
                    </TabsList>
                </Tabs>
            )}

            {!instituteId ? (
                <ErrorState title={t('filters.noInstitute')} />
            ) : tabbed && logTab === 'intel' ? null : (
                <CallLogTab
                    instituteId={instituteId}
                    fromDate={applied.from}
                    toDate={applied.to}
                    fromTs={applied.fromTs}
                    toTs={applied.toTs}
                    teamId={teamId}
                    counsellorUserId={counsellorUserId}
                />
            )}

            {/* AI Call Intelligence analytics — team quality, outcome/sentiment mix,
                per-counsellor leaderboard. Only when the institute has it enabled. */}
            {instituteId && callIntelligenceEnabled && (!tabbed || logTab === 'intel') && (
                <div className="flex flex-col gap-3">
                    <h2 className="text-title text-neutral-900">
                        {t('callIntelligence.heading')}
                    </h2>
                    <CallIntelligenceTab
                        instituteId={instituteId}
                        fromDate={applied.from}
                        toDate={applied.to}
                        teamId={teamId}
                        counsellorUserId={counsellorUserId}
                    />
                    {/* Whole-team coaching from all analyzed calls — weakest skills,
                        recurring themes and objections across the team. */}
                    <TeamCoachingSection
                        instituteId={instituteId}
                        fromMillis={new Date(applied.from).getTime()}
                        toMillis={new Date(`${applied.to}T23:59:59`).getTime()}
                    />
                </div>
            )}
        </div>
    );
}

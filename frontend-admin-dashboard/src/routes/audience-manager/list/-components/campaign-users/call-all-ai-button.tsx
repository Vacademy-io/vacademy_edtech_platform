import { useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Robot } from '@phosphor-icons/react';
import { toast } from 'sonner';
import { Trans, useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { useAiCallButtonEnabled, useAiCallingTimezone } from '@/components/shared/leads';
import { AiCallChooserFields } from '@/components/shared/leads/ai-call-chooser';
import { startAiCallCampaign } from '@/components/shared/leads/services/start-ai-campaign';
import { CampaignProgressDialog } from './campaign-progress-dialog';
import { buildTimezoneOptions } from '@/routes/study-library/live-session/schedule/-constants/options';
import { fetchBulkRunSummary } from '@/components/shared/leads/services/start-ai-campaign';

interface CallAllWithAiButtonProps {
    /** Audience/campaign id — the lead list to call. */
    audienceId: string;
    instituteId?: string;
    /** Total leads currently in the list (drives the disabled state before the dry run). */
    totalElements: number;
    /** The rows the admin has check-selected (responseId → name); enables "only selected". */
    selectedLeads?: Map<string, { userId: string; responseId: string; name: string }>;
    /** Names of the leads on the loaded page (responseId → name), so the progress list can
     *  name them when the whole list is called, not only the ticked rows. */
    pageLeadNames?: Map<string, string>;
}

/**
 * Toolbar action on a campaign's lead list: place an AI call to every eligible lead
 * in the list. Opens a confirm dialog that first does a server dry run (counts the
 * eligible leads without dialing), then, on confirm, fires the bulk campaign — the
 * backend paces the calls and each outcome/assignment lands via the webhook.
 * Hidden unless AI calling's lead-list surface is enabled (same gate as the per-row
 * robot button), so it never shows for institutes not using AI calling.
 */
export function CallAllWithAiButton({
    audienceId,
    instituteId,
    totalElements,
    selectedLeads,
    pageLeadNames,
}: CallAllWithAiButtonProps) {
    const { t } = useTranslation('audienceManagerCallAllAiButton');
    const enabled = useAiCallButtonEnabled();
    const queryClient = useQueryClient();
    const [open, setOpen] = useState(false);
    // Chooser: '' = default agent / auto number (only shown when >1 exists).
    const [agentId, setAgentId] = useState('');
    const [numberId, setNumberId] = useState('');
    // Is a run for this audience still going? Drives the "view progress" button, so a
    // run outlives the dialog that started it.
    const activeRun = useQuery({
        queryKey: ['ai-bulk-run-summary', audienceId, instituteId],
        queryFn: () => fetchBulkRunSummary(audienceId, instituteId!),
        enabled: !!instituteId && !!audienceId,
        refetchInterval: 15000,
        retry: false,
    });

    /** Names for the rows we know; unknown leads fall back to their number. */
    const buildLeadNames = () => {
        const names = new Map<string, string>(pageLeadNames ?? []);
        selectedLeads?.forEach((v, k) => names.set(k, v.name));
        return names;
    };

    // Scope: when rows are checked, default to calling only those.
    const selectedCount = selectedLeads?.size ?? 0;
    const [scope, setScope] = useState<'selected' | 'all'>('selected');
    const effectiveScope = selectedCount > 0 ? scope : 'all';
    // Calls in parallel (completion-aware window server-side). 1 = one at a time.
    const [parallel, setParallel] = useState('1');
    // When to call: now, or queued for a chosen time. The picker holds a wall-clock
    // "YYYY-MM-DDTHH:mm" in the selected timezone (default: the institute's AI
    // calling timezone, the zone calling hours use), NOT the browser's. Both the
    // time and the zone are sent for the server to read the time in that zone.
    const defaultTimeZone = useAiCallingTimezone();
    const [pickedTimeZone, setPickedTimeZone] = useState('');
    const timeZone = pickedTimeZone || defaultTimeZone;
    const browserTimeZone = Intl.DateTimeFormat().resolvedOptions().timeZone;
    const { t: tOptions } = useTranslation('studyLibraryOptions');
    const timeZoneOptions = useMemo(() => {
        const options = buildTimezoneOptions(tOptions).map((o) => ({
            value: o.value,
            label: o.label,
        }));
        // The institute's zone must always be pickable, even when the curated list
        // lacks it, so the default is never a value the dropdown cannot show.
        if (!options.some((o) => o.value === defaultTimeZone)) {
            options.unshift({ value: defaultTimeZone, label: defaultTimeZone });
        }
        return options.map((o) =>
            o.value === defaultTimeZone
                ? { ...o, label: t('body.when.defaultZoneOption', { label: o.label }) }
                : o
        );
    }, [tOptions, t, defaultTimeZone]);
    const [when, setWhen] = useState<'now' | 'later'>('now');
    const [scheduleAt, setScheduleAt] = useState('');
    const scheduleError = when === 'later' ? validateSchedule(scheduleAt, timeZone, t) : null;
    const scheduledLabel =
        when === 'later' && !scheduleError ? formatWallClock(scheduleAt) : null;
    // Same moment on the admin's own clock, shown only when the zones differ.
    const browserEquivalent =
        scheduledLabel && !sameOffsetNow(timeZone, browserTimeZone)
            ? new Date(zonedWallClockToEpoch(scheduleAt, timeZone)).toLocaleString(undefined, {
                  day: 'numeric',
                  month: 'short',
                  hour: 'numeric',
                  minute: '2-digit',
              })
            : null;
    // Live progress dialog state for the just-started run.
    const [progress, setProgress] = useState<{
        startedAtMs: number;
        expectedTotal: number;
        leadNames: Map<string, string>;
        parallel: number;
    } | null>(null);

    // Dry run: count eligible leads for the confirm copy, WITHOUT placing any calls.
    const preview = useQuery({
        queryKey: ['ai-campaign-preview', audienceId, instituteId],
        queryFn: () => startAiCallCampaign({ audienceId, instituteId: instituteId!, dryRun: true }),
        enabled: open && !!instituteId,
        staleTime: 0,
        gcTime: 0,
        retry: false,
    });

    const start = useMutation({
        mutationFn: () => {
            return startAiCallCampaign({
                audienceId,
                instituteId: instituteId!,
                dryRun: false,
                campaignId: agentId || undefined,
                preferredNumberId: numberId || undefined,
                responseIds:
                    effectiveScope === 'selected' && selectedLeads
                        ? Array.from(selectedLeads.keys())
                        : undefined,
                parallel: Number(parallel) || 1,
                scheduledAt: when === 'later' ? scheduleAt : undefined,
                scheduledTimeZone: when === 'later' ? timeZone : undefined,
            });
        },
        onSuccess: (res) => {
            // dispatched=false means nothing was queued (e.g. every eligible lead was
            // already AI-called inside the cooldown). Reporting that as success left the
            // user believing calls were going out when none were.
            if (!res.dispatched) {
                toast.warning(res.message || t('toast.noneDispatched'));
                setOpen(false);
                return;
            }
            if (when === 'later') {
                // Nothing dials yet, so there is no live progress to show. The calls
                // sit in the Call Queue until their time and can be cancelled there.
                toast.success(
                    res.message ||
                        t('toast.scheduled', {
                            count: res.eligible,
                            time: formatWallClock(scheduleAt),
                        })
                );
                setOpen(false);
                setWhen('now');
                setScheduleAt('');
                setPickedTimeZone('');
                queryClient.invalidateQueries({
                    queryKey: ['ai-bulk-run-summary', audienceId, instituteId],
                });
                return;
            }
            toast.success(res.message || t('toast.queued', { count: res.eligible }));
            setOpen(false);
            // Live progress: names for the rows we know (selected scope has them all;
            // 'all' scope labels rows for leads on the loaded page, others fall back).
            setProgress({
                startedAtMs: Date.now() - 30_000, // small skew guard for server clock
                expectedTotal: res.eligible,
                leadNames: buildLeadNames(),
                parallel: Number(parallel) || 1,
            });
            queryClient.invalidateQueries({ queryKey: ['campaignUsers', audienceId] });
        },
        onError: (err) => toast.error(errMsg(err, t)),
    });

    if (!enabled) return null;

    const eligible = preview.data?.eligible ?? 0;
    const totalInList = preview.data?.total ?? totalElements;
    // The number the button will actually dial under the chosen scope. Selected rows
    // are re-checked server-side for eligibility, so this is an upper bound there.
    const callCount =
        effectiveScope === 'selected'
            ? Math.min(selectedCount, eligible || selectedCount)
            : eligible;
    const previewError = preview.isError ? errMsg(preview.error, t) : null;

    const footer = (
        <div className="flex w-full items-center justify-end gap-2">
            <MyButton buttonType="secondary" scale="small" onClick={() => setOpen(false)}>
                {t('footer.cancel')}
            </MyButton>
            <MyButton
                buttonType="primary"
                scale="small"
                disable={
                    preview.isLoading ||
                    !!previewError ||
                    eligible === 0 ||
                    start.isPending ||
                    !!scheduleError
                }
                onClick={() => start.mutate()}
            >
                {start.isPending
                    ? t('footer.starting')
                    : scheduledLabel
                      ? callCount > 0
                          ? t('footer.scheduleLeads', { count: callCount, time: scheduledLabel })
                          : t('footer.scheduleLeadsGeneric')
                      : callCount > 0
                        ? t('footer.callLeads', { count: callCount })
                        : t('footer.callLeadsGeneric')}
            </MyButton>
        </div>
    );

    return (
        <>
            <Button
                variant="outline"
                size="sm"
                className="h-10"
                disabled={!totalElements || !instituteId}
                onClick={() => setOpen(true)}
            >
                <Robot className="mr-1.5 size-4" />
                {t('button.label')}
            </Button>

            {/* A run outlives the dialog by hours, and closing it used to lose the only
                view of it. This brings it back for as long as anything is unfinished. */}
            {activeRun.data && !activeRun.data.runFinished && activeRun.data.total > 0 && (
                <Button
                    variant="ghost"
                    size="sm"
                    className="h-10"
                    onClick={() =>
                        setProgress({
                            startedAtMs: Date.now(),
                            expectedTotal: activeRun.data?.total ?? 0,
                            leadNames: buildLeadNames(),
                            parallel: Number(parallel) || 1,
                        })
                    }
                >
                    <Robot className="mr-1.5 size-4 animate-pulse text-primary-500" />
                    {t('button.viewProgress', {
                        defaultValue: 'View AI call progress',
                    })}
                </Button>
            )}

            <MyDialog
                heading={t('dialog.heading')}
                open={open}
                onOpenChange={setOpen}
                dialogWidth="w-full max-w-md"
                footer={footer}
            >
                <div className="space-y-3 text-body">
                    {preview.isLoading && (
                        <p className="text-neutral-500">{t('body.checkingEligibility')}</p>
                    )}
                    {previewError && <p className="text-danger-600">{previewError}</p>}
                    {!preview.isLoading && !previewError && (
                        <>
                            <p>
                                <Trans
                                    t={t}
                                    i18nKey="body.eligibleOfTotal"
                                    count={totalInList}
                                    values={{ eligible }}
                                    components={{ bold: <span className="font-semibold" /> }}
                                />
                            </p>
                            <p className="text-caption text-neutral-500">{t('body.disclaimer')}</p>
                            {eligible === 0 && (
                                <p className="text-warning-600">{t('body.noneEligible')}</p>
                            )}
                            {eligible > 0 && selectedCount > 0 && (
                                <div className="space-y-1.5">
                                    <Label>{t('body.scope.label')}</Label>
                                    <RadioGroup
                                        value={effectiveScope}
                                        onValueChange={(v) => setScope(v as 'selected' | 'all')}
                                        className="gap-1.5"
                                    >
                                        <div className="flex items-center gap-2">
                                            <RadioGroupItem
                                                value="selected"
                                                id="ai-scope-selected"
                                            />
                                            <Label
                                                htmlFor="ai-scope-selected"
                                                className="font-normal"
                                            >
                                                {t('body.scope.selectedOption', {
                                                    count: selectedCount,
                                                })}
                                            </Label>
                                        </div>
                                        <div className="flex items-center gap-2">
                                            <RadioGroupItem value="all" id="ai-scope-all" />
                                            <Label htmlFor="ai-scope-all" className="font-normal">
                                                {t('body.scope.allOption', { count: eligible })}
                                            </Label>
                                        </div>
                                    </RadioGroup>
                                </div>
                            )}
                            {eligible > 0 && (
                                <div className="space-y-1.5">
                                    <Label>{t('body.when.label')}</Label>
                                    <RadioGroup
                                        value={when}
                                        onValueChange={(v) => {
                                            setWhen(v as 'now' | 'later');
                                            // Default picked here, once the institute's
                                            // timezone has loaded, not at first render.
                                            if (v === 'later' && !scheduleAt) {
                                                setScheduleAt(defaultScheduleValue(timeZone));
                                            }
                                        }}
                                        className="gap-1.5"
                                    >
                                        <div className="flex items-center gap-2">
                                            <RadioGroupItem value="now" id="ai-when-now" />
                                            <Label htmlFor="ai-when-now" className="font-normal">
                                                {t('body.when.nowOption')}
                                            </Label>
                                        </div>
                                        <div className="flex items-center gap-2">
                                            <RadioGroupItem value="later" id="ai-when-later" />
                                            <Label htmlFor="ai-when-later" className="font-normal">
                                                {t('body.when.laterOption')}
                                            </Label>
                                        </div>
                                    </RadioGroup>
                                    {when === 'later' && (
                                        <div className="space-y-1">
                                            <Input
                                                type="datetime-local"
                                                value={scheduleAt}
                                                min={wallClockInZone(new Date(), timeZone)}
                                                max={wallClockInZone(
                                                    new Date(Date.now() + MAX_SCHEDULE_AHEAD_MS),
                                                    timeZone
                                                )}
                                                onChange={(e) => setScheduleAt(e.target.value)}
                                                aria-label={t('body.when.pickerLabel', {
                                                    timeZone,
                                                })}
                                                aria-invalid={!!scheduleError}
                                            />
                                            <Select
                                                value={timeZone}
                                                onValueChange={setPickedTimeZone}
                                            >
                                                <SelectTrigger
                                                    aria-label={t('body.when.zoneLabel')}
                                                >
                                                    <SelectValue />
                                                </SelectTrigger>
                                                <SelectContent>
                                                    {timeZoneOptions.map((o) => (
                                                        <SelectItem key={o.value} value={o.value}>
                                                            {o.label}
                                                        </SelectItem>
                                                    ))}
                                                </SelectContent>
                                            </Select>
                                            {browserEquivalent && (
                                                <p className="text-caption text-neutral-600">
                                                    {t('body.when.localEquivalent', {
                                                        local: browserEquivalent,
                                                    })}
                                                </p>
                                            )}
                                            {scheduleError ? (
                                                <p className="text-caption text-danger-600">
                                                    {scheduleError}
                                                </p>
                                            ) : (
                                                <p className="text-caption text-neutral-500">
                                                    {t('body.when.caption')}
                                                </p>
                                            )}
                                        </div>
                                    )}
                                </div>
                            )}
                            {eligible > 0 && (
                                <div className="space-y-1.5">
                                    <Label>{t('body.parallel.label')}</Label>
                                    <Select value={parallel} onValueChange={setParallel}>
                                        <SelectTrigger>
                                            <SelectValue />
                                        </SelectTrigger>
                                        <SelectContent>
                                            <SelectItem value="1">
                                                {t('body.parallel.options.one')}
                                            </SelectItem>
                                            <SelectItem value="2">
                                                {t('body.parallel.options.two')}
                                            </SelectItem>
                                            <SelectItem value="3">
                                                {t('body.parallel.options.three')}
                                            </SelectItem>
                                        </SelectContent>
                                    </Select>
                                    <p className="text-caption text-neutral-500">
                                        {t('body.parallel.caption')}
                                    </p>
                                </div>
                            )}
                            {eligible > 0 && (
                                <AiCallChooserFields
                                    agentId={agentId}
                                    onAgentChange={setAgentId}
                                    numberId={numberId}
                                    onNumberChange={setNumberId}
                                />
                            )}
                        </>
                    )}
                </div>
            </MyDialog>

            {progress && (
                <CampaignProgressDialog
                    open={!!progress}
                    onOpenChange={(o) => !o && setProgress(null)}
                    audienceId={audienceId}
                    instituteId={instituteId!}
                    expectedTotal={progress.expectedTotal}
                    leadNames={progress.leadNames}
                />
            )}
        </>
    );
}

/** Matches the server's cap (AiCallCampaignService.MAX_SCHEDULE_AHEAD). */
const MAX_SCHEDULE_AHEAD_MS = 30 * 24 * 60 * 60 * 1000;

// ── Wall-clock helpers ──────────────────────────────────────────────────────
// The picker's "YYYY-MM-DDTHH:mm" is a wall-clock time in the institute's AI
// calling timezone, which may differ from the browser's. These convert between
// that and real instants with Intl, so no date library is needed.

const pad2 = (n: number) => String(n).padStart(2, '0');

/** "YYYY-MM-DDTHH:mm" → its fields, or null when it is not one. */
function parseWallClock(value: string): [number, number, number, number, number] | null {
    const m = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})/.exec(value);
    if (!m) return null;
    return [Number(m[1]), Number(m[2]), Number(m[3]), Number(m[4]), Number(m[5])];
}

/** Fields → "YYYY-MM-DDTHH:mm", normalising overflow (hour 24 → next day) via UTC. */
function buildWallClock(y: number, mo: number, d: number, h: number, mi: number): string {
    const u = new Date(Date.UTC(y, mo - 1, d, h, mi));
    return `${u.getUTCFullYear()}-${pad2(u.getUTCMonth() + 1)}-${pad2(u.getUTCDate())}T${pad2(
        u.getUTCHours()
    )}:${pad2(u.getUTCMinutes())}`;
}

/** The wall clock in {@code timeZone} at instant {@code d}, as "YYYY-MM-DDTHH:mm". */
function wallClockInZone(d: Date, timeZone: string): string {
    const parts = new Intl.DateTimeFormat('en-US', {
        timeZone,
        year: 'numeric',
        month: '2-digit',
        day: '2-digit',
        hour: '2-digit',
        minute: '2-digit',
        hourCycle: 'h23',
    }).formatToParts(d);
    const get = (type: string) => Number(parts.find((p) => p.type === type)?.value ?? 0);
    return buildWallClock(get('year'), get('month'), get('day'), get('hour'), get('minute'));
}

/** How far {@code timeZone} is ahead of UTC at instant {@code ms}, in ms. */
function zoneOffsetMs(ms: number, timeZone: string): number {
    const f = parseWallClock(wallClockInZone(new Date(ms), timeZone));
    if (!f) return 0;
    const asUtc = Date.UTC(f[0], f[1] - 1, f[2], f[3], f[4]);
    return asUtc - Math.floor(ms / 60000) * 60000;
}

/** A wall-clock time in {@code timeZone} → epoch ms (NaN when unreadable). */
function zonedWallClockToEpoch(value: string, timeZone: string): number {
    const f = parseWallClock(value);
    if (!f) return NaN;
    const guess = Date.UTC(f[0], f[1] - 1, f[2], f[3], f[4]);
    // Second pass settles times near a DST change, where the offset differs.
    const first = guess - zoneOffsetMs(guess, timeZone);
    return guess - zoneOffsetMs(first, timeZone);
}

/** Do the two zones currently share a UTC offset (so no "your time" hint is needed)? */
function sameOffsetNow(a: string, b: string): boolean {
    const now = Date.now();
    return zoneOffsetMs(now, a) === zoneOffsetMs(now, b);
}

/** Default pick: the top of the next hour in {@code timeZone}, at least 30 minutes away. */
function defaultScheduleValue(timeZone: string): string {
    const f = parseWallClock(wallClockInZone(new Date(Date.now() + 30 * 60 * 1000), timeZone));
    if (!f) return '';
    return buildWallClock(f[0], f[1], f[2], f[3] + 1, 0);
}

function validateSchedule(value: string, timeZone: string, t: TFunction): string | null {
    const ms = zonedWallClockToEpoch(value, timeZone);
    if (Number.isNaN(ms)) return t('body.when.errors.missing');
    if (ms <= Date.now()) return t('body.when.errors.past');
    if (ms > Date.now() + MAX_SCHEDULE_AHEAD_MS) return t('body.when.errors.tooFar');
    return null;
}

/** "6 Dec, 10:00 AM": the wall clock exactly as picked, with no zone conversion. */
function formatWallClock(value: string): string {
    const f = parseWallClock(value);
    if (!f) return value;
    return new Date(Date.UTC(f[0], f[1] - 1, f[2], f[3], f[4])).toLocaleString(undefined, {
        timeZone: 'UTC',
        day: 'numeric',
        month: 'short',
        hour: 'numeric',
        minute: '2-digit',
    });
}

function errMsg(err: unknown, t: TFunction): string {
    if (err && typeof err === 'object') {
        const e = err as {
            response?: { data?: { ex?: string; message?: string } };
            message?: string;
        };
        if (typeof e.response?.data?.ex === 'string') return e.response.data.ex;
        if (typeof e.response?.data?.message === 'string') return e.response.data.message;
        if (typeof e.message === 'string') return e.message;
    }
    return t('errors.startFailed');
}

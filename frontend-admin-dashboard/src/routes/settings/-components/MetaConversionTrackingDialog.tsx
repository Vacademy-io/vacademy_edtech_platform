import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import {
    ArrowSquareOut,
    CheckCircle,
    Info,
    PaperPlaneTilt,
    Target,
    WarningCircle,
} from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { StatusChip, type StatusType } from '@/components/design-system/status-chips';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Checkbox } from '@/components/ui/checkbox';
import { Switch } from '@/components/ui/switch';
import { Skeleton } from '@/components/ui/skeleton';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { Form, FormControl, FormField, FormItem, FormMessage } from '@/components/ui/form';
import { cn } from '@/lib/utils';
import { hasHierarchy, useLeadStatuses } from '@/hooks/use-lead-statuses';
import {
    fetchMetaCapi,
    fetchMetaCapiLog,
    metaCapiLogQueryKey,
    metaCapiQueryKey,
    saveMetaCapi,
    testMetaCapi,
    type MetaCapiLogRow,
    type MetaCapiStatus,
    type MetaCapiTestResult,
} from '../-services/ad-platform-service';

const EVENTS_MANAGER_URL = 'https://business.facebook.com/events_manager2';
const DIGITS = /^\d+$/;

/** Server LocalDateTime strings are zone-less UTC; instants already carry a zone. */
function parseServerTime(value: string | null | undefined): Date | null {
    if (!value) return null;
    const d = new Date(/([zZ]|[+-]\d\d:\d\d)$/.test(value) ? value : `${value}Z`);
    return Number.isNaN(d.getTime()) ? null : d;
}

function formatTime(value: string | null | undefined): string {
    const d = parseServerTime(value);
    return d ? d.toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' }) : '-';
}

function apiError(err: unknown, fallback: string): string {
    const e = err as { response?: { data?: { ex?: string; message?: string } }; message?: string };
    return e?.response?.data?.ex ?? e?.response?.data?.message ?? e?.message ?? fallback;
}

/** Overall state shown at the top of the dialog. */
function capiChip(
    status: MetaCapiStatus | undefined,
    t: TFunction
): { text: string; type: StatusType } {
    if (!status || (!status.enabled && !status.datasetId)) {
        return { text: t('capi.state.notSetUp'), type: 'INFO' };
    }
    if (!status.enabled) return { text: t('capi.state.off'), type: 'INFO' };
    if (status.status === 'TOKEN_INVALID')
        return { text: t('capi.state.actionNeeded'), type: 'DANGER' };
    if (status.lastSentAt) return { text: t('capi.state.sending'), type: 'SUCCESS' };
    return { text: t('capi.state.waiting'), type: 'WARNING' };
}

// ── Settings form ────────────────────────────────────────────────────────────

function buildSchema(hasStoredToken: boolean, formCount: number, t: TFunction) {
    return z
        .object({
            enabled: z.boolean(),
            datasetId: z.string().trim(),
            accessToken: z.string().trim(),
            excludedStatusKeys: z.array(z.string()),
            excludedConnectorIds: z.array(z.string()),
        })
        .superRefine((v, ctx) => {
            if (v.datasetId && !DIGITS.test(v.datasetId)) {
                ctx.addIssue({
                    code: 'custom',
                    path: ['datasetId'],
                    message: t('capi.errors.datasetDigits'),
                });
            }
            if (v.enabled && !v.datasetId) {
                ctx.addIssue({
                    code: 'custom',
                    path: ['datasetId'],
                    message: t('capi.errors.datasetRequired'),
                });
            }
            if (v.enabled && !v.accessToken && !hasStoredToken) {
                ctx.addIssue({
                    code: 'custom',
                    path: ['accessToken'],
                    message: t('capi.errors.tokenRequired'),
                });
            }
            if (v.enabled && formCount > 0 && v.excludedConnectorIds.length >= formCount) {
                ctx.addIssue({
                    code: 'custom',
                    path: ['excludedConnectorIds'],
                    message: t('capi.errors.formsRequired'),
                });
            }
            if (v.accessToken && /\s/.test(v.accessToken)) {
                ctx.addIssue({
                    code: 'custom',
                    path: ['accessToken'],
                    message: t('capi.errors.tokenSpaces'),
                });
            }
        });
}

type SettingsValues = z.infer<ReturnType<typeof buildSchema>>;

/** Forms the admin left out, as stored on the server. */
function excludedFromServer(status: MetaCapiStatus): string[] {
    return (status.forms ?? []).filter((f) => !f.included).map((f) => f.connectorId);
}

function SetupGuide() {
    const { t } = useTranslation('settingsIntegration');
    return (
        <div className="space-y-3 rounded-lg border border-neutral-200 bg-neutral-50 p-4">
            <div className="flex flex-col gap-1 sm:flex-row sm:items-center sm:justify-between sm:gap-2">
                <p className="text-subtitle font-semibold text-neutral-700">
                    {t('capi.guide.title')}
                </p>
                <a
                    href={EVENTS_MANAGER_URL}
                    target="_blank"
                    rel="noreferrer"
                    className="inline-flex shrink-0 items-center gap-1 text-caption font-medium text-primary-500 hover:underline"
                >
                    {t('capi.guide.openEventsManager')}
                    <ArrowSquareOut className="size-3.5" />
                </a>
            </div>
            <ol className="list-decimal space-y-1.5 ps-5 text-body text-neutral-600">
                <li>{t('capi.guide.step1')}</li>
                <li>{t('capi.guide.step2')}</li>
                <li>{t('capi.guide.step3')}</li>
                <li>{t('capi.guide.step4')}</li>
                <li>{t('capi.guide.step5')}</li>
                <li>{t('capi.guide.step6')}</li>
            </ol>
            <p className="text-caption text-neutral-500">{t('capi.guide.requirements')}</p>
        </div>
    );
}

function SettingsTab({ instituteId, status }: { instituteId: string; status: MetaCapiStatus }) {
    const { t } = useTranslation('settingsIntegration');
    const queryClient = useQueryClient();
    const { statuses, isLoading: statusesLoading } = useLeadStatuses();
    const forms = status.forms ?? [];
    const schema = useMemo(
        () => buildSchema(status.hasAccessToken, forms.length, t),
        [status.hasAccessToken, forms.length, t]
    );

    const form = useForm<SettingsValues>({
        resolver: zodResolver(schema),
        defaultValues: {
            enabled: status.enabled,
            datasetId: status.datasetId ?? '',
            accessToken: '',
            excludedStatusKeys: status.excludedStatusKeys ?? [],
            excludedConnectorIds: excludedFromServer(status),
        },
    });

    // Fresh server state (after a save or refetch) becomes the new baseline.
    useEffect(() => {
        form.reset({
            enabled: status.enabled,
            datasetId: status.datasetId ?? '',
            accessToken: '',
            excludedStatusKeys: status.excludedStatusKeys ?? [],
            excludedConnectorIds: excludedFromServer(status),
        });
    }, [status, form]);

    const save = useMutation({
        mutationFn: (v: SettingsValues) =>
            saveMetaCapi(instituteId, {
                enabled: v.enabled,
                datasetId: v.datasetId || undefined,
                accessToken: v.accessToken || undefined,
                excludedStatusKeys: v.excludedStatusKeys,
                excludedConnectorIds: v.excludedConnectorIds,
            }),
        onSuccess: (saved) => {
            queryClient.setQueryData(metaCapiQueryKey(instituteId), saved);
            queryClient.invalidateQueries({ queryKey: ['ad-connectors'] });
            toast.success(saved.enabled ? t('capi.toasts.savedOn') : t('capi.toasts.savedOff'));
        },
        onError: (err) => toast.error(apiError(err, t('capi.toasts.saveFailed'))),
    });

    // Meta events are sent per STAGE key, so only stages (top-level statuses) can be excluded.
    const allActive = statuses.filter((s) => s.is_active);
    const grouped = hasHierarchy(allActive);
    const activeStatuses = grouped ? allActive.filter((s) => !s.parent_id) : allActive;

    return (
        <Form {...form}>
            <form onSubmit={form.handleSubmit((v) => save.mutateAsync(v))} className="space-y-5">
                <SetupGuide />

                <FormField
                    control={form.control}
                    name="enabled"
                    render={({ field }) => (
                        <FormItem className="flex items-center justify-between gap-4 rounded-lg border border-neutral-200 p-4">
                            <div className="space-y-0.5">
                                <p className="text-subtitle font-semibold text-neutral-700">
                                    {t('capi.form.enabledLabel')}
                                </p>
                                <p className="text-caption text-neutral-500">
                                    {t('capi.form.enabledHelp')}
                                </p>
                            </div>
                            <FormControl>
                                <Switch checked={field.value} onCheckedChange={field.onChange} />
                            </FormControl>
                        </FormItem>
                    )}
                />

                <div className="grid gap-4 sm:grid-cols-2">
                    <FormField
                        control={form.control}
                        name="datasetId"
                        render={({ field }) => (
                            <FormItem>
                                <FormControl>
                                    <MyInput
                                        label={t('capi.form.datasetLabel')}
                                        inputPlaceholder="123456789012345"
                                        input={field.value}
                                        onChangeFunction={(e) => field.onChange(e.target.value)}
                                        onBlur={field.onBlur}
                                        inputMode="numeric"
                                        className="font-mono sm:w-full"
                                    />
                                </FormControl>
                                <p className="text-caption text-neutral-500">
                                    {t('capi.form.datasetHelp')}
                                </p>
                                <FormMessage />
                            </FormItem>
                        )}
                    />
                    <FormField
                        control={form.control}
                        name="accessToken"
                        render={({ field }) => (
                            <FormItem>
                                <FormControl>
                                    <MyInput
                                        label={t('capi.form.tokenLabel')}
                                        inputType="password"
                                        inputPlaceholder={
                                            status.hasAccessToken
                                                ? t('capi.form.tokenSavedPlaceholder')
                                                : t('capi.form.tokenPlaceholder')
                                        }
                                        input={field.value}
                                        onChangeFunction={(e) => field.onChange(e.target.value)}
                                        onBlur={field.onBlur}
                                        className="sm:w-full"
                                    />
                                </FormControl>
                                <p className="text-caption text-neutral-500">
                                    {t('capi.form.tokenHelp')}
                                </p>
                                <FormMessage />
                            </FormItem>
                        )}
                    />
                </div>

                <FormField
                    control={form.control}
                    name="excludedConnectorIds"
                    render={({ field }) => (
                        <FormItem className="space-y-2">
                            <div>
                                <p className="text-subtitle font-semibold text-neutral-700">
                                    {t('capi.form.formsLabel')}
                                </p>
                                <p className="text-caption text-neutral-500">
                                    {t('capi.form.formsHelp')}
                                </p>
                            </div>
                            {forms.length === 0 ? (
                                <p className="text-caption text-neutral-500">
                                    {t('capi.form.formsEmpty')}
                                </p>
                            ) : (
                                <div className="grid gap-2 sm:grid-cols-2">
                                    {forms.map((f) => {
                                        const included = !field.value.includes(f.connectorId);
                                        return (
                                            <label
                                                key={f.connectorId}
                                                className="flex cursor-pointer items-center gap-2 rounded-md border border-neutral-200 px-3 py-2 text-body text-neutral-700 hover:bg-neutral-50"
                                            >
                                                <Checkbox
                                                    checked={included}
                                                    onCheckedChange={(checked) =>
                                                        field.onChange(
                                                            checked
                                                                ? field.value.filter(
                                                                      (id) => id !== f.connectorId
                                                                  )
                                                                : [...field.value, f.connectorId]
                                                        )
                                                    }
                                                />
                                                <span className="truncate">{f.formName}</span>
                                            </label>
                                        );
                                    })}
                                </div>
                            )}
                            <FormMessage />
                        </FormItem>
                    )}
                />

                <FormField
                    control={form.control}
                    name="excludedStatusKeys"
                    render={({ field }) => (
                        <FormItem className="space-y-2">
                            <div>
                                <p className="text-subtitle font-semibold text-neutral-700">
                                    {t('capi.form.stagesLabel')}
                                </p>
                                <p className="text-caption text-neutral-500">
                                    {t('capi.form.stagesHelp', {
                                        initial: status.initialEventName,
                                    })}
                                </p>
                                {grouped && (
                                    <p className="text-caption text-neutral-500">
                                        {t('capi.form.stagesSubStatusHint', {
                                            defaultValue: 'Sub-statuses are sent as their stage',
                                        })}
                                    </p>
                                )}
                            </div>
                            {statusesLoading ? (
                                <Skeleton className="h-20 w-full" />
                            ) : activeStatuses.length === 0 ? (
                                <p className="text-caption text-neutral-500">
                                    {t('capi.form.stagesEmpty')}
                                </p>
                            ) : (
                                <div className="grid gap-2 sm:grid-cols-2">
                                    {activeStatuses.map((s) => {
                                        const sent = !field.value.includes(s.status_key);
                                        return (
                                            <label
                                                key={s.id}
                                                className="flex cursor-pointer items-center gap-2 rounded-md border border-neutral-200 px-3 py-2 text-body text-neutral-700 hover:bg-neutral-50"
                                            >
                                                <Checkbox
                                                    checked={sent}
                                                    onCheckedChange={(checked) =>
                                                        field.onChange(
                                                            checked
                                                                ? field.value.filter(
                                                                      (k) => k !== s.status_key
                                                                  )
                                                                : [...field.value, s.status_key]
                                                        )
                                                    }
                                                />
                                                <span className="truncate">{s.label}</span>
                                                <span className="ms-auto font-mono text-caption text-neutral-400">
                                                    {s.status_key}
                                                </span>
                                            </label>
                                        );
                                    })}
                                </div>
                            )}
                            {!statusesLoading &&
                                activeStatuses.length > 0 &&
                                activeStatuses.length -
                                    activeStatuses.filter((s) => field.value.includes(s.status_key))
                                        .length <
                                    2 && (
                                    <p className="text-caption text-warning-700">
                                        {t('capi.form.stagesTooFew')}
                                    </p>
                                )}
                        </FormItem>
                    )}
                />

                <div className="flex justify-end">
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        type="button"
                        onAsyncClick={form.handleSubmit((v) => save.mutateAsync(v))}
                        loadingText={t('capi.form.saving')}
                    >
                        {t('capi.form.save')}
                    </MyButton>
                </div>
            </form>
        </Form>
    );
}

// ── Test send ────────────────────────────────────────────────────────────────

function TestTab({ instituteId, status }: { instituteId: string; status: MetaCapiStatus }) {
    const { t } = useTranslation('settingsIntegration');
    const queryClient = useQueryClient();
    const [code, setCode] = useState('');
    const [leadId, setLeadId] = useState('');
    const [codeError, setCodeError] = useState<string | null>(null);
    const [result, setResult] = useState<MetaCapiTestResult | null>(null);

    const ready = !!status.datasetId && status.hasAccessToken;

    const send = async () => {
        if (!code.trim()) {
            setCodeError(t('capi.test.codeRequired'));
            return;
        }
        setCodeError(null);
        try {
            const r = await testMetaCapi(instituteId, code.trim(), leadId.trim() || undefined);
            setResult(r);
            queryClient.invalidateQueries({ queryKey: metaCapiQueryKey(instituteId) });
        } catch (err) {
            setResult({
                success: false,
                eventsReceived: 0,
                fbtraceId: null,
                matchKey: null,
                message: apiError(err, t('capi.test.failed')),
            });
        }
    };

    if (!ready) {
        return (
            <Alert>
                <Info className="size-4" />
                <AlertTitle>{t('capi.test.notReadyTitle')}</AlertTitle>
                <AlertDescription>{t('capi.test.notReadyBody')}</AlertDescription>
            </Alert>
        );
    }

    return (
        <div className="space-y-4">
            <p className="text-body text-neutral-600">{t('capi.test.intro')}</p>
            <div className="grid gap-4 sm:grid-cols-2">
                <MyInput
                    label={t('capi.test.codeLabel')}
                    required
                    inputPlaceholder="TEST12345"
                    input={code}
                    onChangeFunction={(e) => setCode(e.target.value)}
                    error={codeError}
                    className="font-mono sm:w-full"
                />
                <div className="space-y-1">
                    <MyInput
                        label={t('capi.test.leadIdLabel')}
                        inputPlaceholder="1234567890123456"
                        input={leadId}
                        onChangeFunction={(e) => setLeadId(e.target.value)}
                        inputMode="numeric"
                        className="font-mono sm:w-full"
                    />
                    <p className="text-caption text-neutral-500">{t('capi.test.leadIdHelp')}</p>
                </div>
            </div>
            <div className="flex justify-end">
                <MyButton
                    buttonType="secondary"
                    scale="medium"
                    onAsyncClick={send}
                    loadingText={t('capi.test.sending')}
                >
                    <PaperPlaneTilt className="size-4" />
                    {t('capi.test.send')}
                </MyButton>
            </div>
            {result && (
                <Alert
                    className={cn(
                        result.success
                            ? 'border-success-400 bg-success-50 [&>svg]:text-success-600'
                            : 'border-danger-400 bg-danger-50 [&>svg]:text-danger-600'
                    )}
                >
                    {result.success ? (
                        <CheckCircle className="size-4 text-success-600" weight="fill" />
                    ) : (
                        <WarningCircle className="size-4 text-danger-600" weight="fill" />
                    )}
                    <AlertTitle className={result.success ? 'text-success-700' : 'text-danger-700'}>
                        {result.success ? t('capi.test.successTitle') : t('capi.test.failedTitle')}
                    </AlertTitle>
                    <AlertDescription className="space-y-1 text-body text-neutral-700">
                        <p>{result.message}</p>
                        {result.matchKey && (
                            <p className="text-caption text-neutral-500">
                                {t('capi.test.matchedBy', {
                                    key: t(`capi.matchKey.${result.matchKey}`),
                                })}
                            </p>
                        )}
                        {result.fbtraceId && (
                            <p className="font-mono text-caption text-neutral-400">
                                fbtrace_id: {result.fbtraceId}
                            </p>
                        )}
                    </AlertDescription>
                </Alert>
            )}
        </div>
    );
}

// ── Activity log ─────────────────────────────────────────────────────────────

const LOG_STATUS: Record<string, StatusType> = {
    SENT: 'SUCCESS',
    FAILED: 'DANGER',
    SKIPPED: 'WARNING',
};

function ActivityTab({ instituteId }: { instituteId: string }) {
    const { t } = useTranslation('settingsIntegration');
    const { data, isLoading, isError, refetch } = useQuery({
        queryKey: metaCapiLogQueryKey(instituteId),
        queryFn: () => fetchMetaCapiLog(instituteId),
    });

    if (isLoading) {
        return (
            <div className="space-y-2">
                {[0, 1, 2].map((i) => (
                    <Skeleton key={i} className="h-12 w-full" />
                ))}
            </div>
        );
    }
    if (isError) {
        return (
            <div className="flex flex-col items-center gap-2 py-6 text-center">
                <p className="text-body text-danger-600">{t('capi.activity.error')}</p>
                <MyButton buttonType="secondary" scale="small" onClick={() => refetch()}>
                    {t('capi.activity.retry')}
                </MyButton>
            </div>
        );
    }
    if (!data || data.length === 0) {
        return (
            <div className="flex flex-col items-center gap-1 rounded-lg border-2 border-dashed border-neutral-200 py-8 text-center">
                <p className="text-body font-medium text-neutral-500">
                    {t('capi.activity.emptyTitle')}
                </p>
                <p className="text-caption text-neutral-400">{t('capi.activity.emptyBody')}</p>
            </div>
        );
    }

    return (
        <ul className="divide-y divide-neutral-100 rounded-lg border border-neutral-200">
            {data.map((row: MetaCapiLogRow) => (
                <li
                    key={`${row.audienceResponseId}:${row.eventName}`}
                    className="flex flex-col gap-1 px-4 py-3 sm:flex-row sm:items-start sm:justify-between"
                >
                    <div className="min-w-0 space-y-0.5">
                        <p className="font-mono text-body font-medium text-neutral-700">
                            {row.eventName}
                        </p>
                        <p className="text-caption text-neutral-500">
                            {row.formName && `${row.formName} · `}
                            {t('capi.activity.stageAt', { time: formatTime(row.eventTime) })}
                            {' · '}
                            {t(`capi.matchKey.${row.matchKey}`)}
                            {row.attempts > 1 &&
                                ` · ${t('capi.activity.attempts', { count: row.attempts })}`}
                        </p>
                        {row.lastError && row.status !== 'SENT' && (
                            <p className="break-words text-caption text-danger-600">
                                {row.lastError}
                            </p>
                        )}
                    </div>
                    <div className="flex shrink-0 flex-col items-start gap-1 sm:items-end">
                        <StatusChip
                            text={t(`capi.logStatus.${row.status}`)}
                            textSize="text-caption"
                            status={LOG_STATUS[row.status] ?? 'INFO'}
                            showIcon={false}
                        />
                        <span className="text-caption text-neutral-400">
                            {formatTime(row.updatedAt)}
                        </span>
                    </div>
                </li>
            ))}
        </ul>
    );
}

// ── Shared status + page panel ───────────────────────────────────────────────

/** Institute conversion tracking settings. One query shared by the panel, table and dialog. */
export function useMetaCapiStatus(instituteId: string, enabled = true) {
    return useQuery({
        queryKey: metaCapiQueryKey(instituteId),
        queryFn: () => fetchMetaCapi(instituteId),
        enabled: enabled && !!instituteId,
        staleTime: 60_000,
    });
}

/**
 * One row above the connector table: the single place to set up conversion tracking
 * for every Meta lead form of the institute.
 */
export function MetaConversionTrackingPanel({
    instituteId,
    onOpen,
}: {
    instituteId: string;
    onOpen: () => void;
}) {
    const { t } = useTranslation('settingsIntegration');
    const { data, isLoading } = useMetaCapiStatus(instituteId);
    const chip = capiChip(data, t);
    const included = (data?.forms ?? []).filter((f) => f.included).length;
    const total = data?.forms?.length ?? 0;
    const configured = !!data && (data.enabled || !!data.datasetId);

    return (
        <div className="flex flex-col gap-3 rounded-lg border border-neutral-200 bg-neutral-50 p-4 sm:flex-row sm:items-center sm:justify-between">
            <div className="flex min-w-0 items-start gap-3">
                <div className="flex size-9 shrink-0 items-center justify-center rounded-md bg-primary-50 text-primary-500">
                    <Target className="size-5" />
                </div>
                <div className="min-w-0 space-y-0.5">
                    <div className="flex flex-wrap items-center gap-2">
                        <p className="text-subtitle font-semibold text-neutral-700">
                            {t('capi.panel.title')}
                        </p>
                        {isLoading ? (
                            <Skeleton className="h-5 w-20" />
                        ) : (
                            data && (
                                <StatusChip
                                    text={chip.text}
                                    textSize="text-caption"
                                    status={chip.type}
                                    showIcon={false}
                                />
                            )
                        )}
                    </div>
                    <p className="text-caption text-neutral-500">
                        {data?.enabled
                            ? t('capi.panel.coverage', { included, total })
                            : t('capi.panel.description')}
                    </p>
                </div>
            </div>
            <MyButton
                buttonType={configured ? 'secondary' : 'primary'}
                scale="medium"
                onClick={onOpen}
                className="shrink-0"
            >
                {configured ? t('capi.panel.manage') : t('capi.panel.setUp')}
            </MyButton>
        </div>
    );
}

// ── Dialog ───────────────────────────────────────────────────────────────────

/**
 * Meta conversion tracking for the whole institute: tells Meta which leads moved through
 * the CRM stages (and converted), so Meta can optimise the ads for leads that turn into
 * students. Set up once: one dataset and token cover every Meta lead form, including
 * forms connected later. Setup, a test send, and the recent send log.
 */
export function MetaConversionTrackingDialog({
    instituteId,
    open,
    onOpenChange,
}: {
    instituteId: string;
    open: boolean;
    onOpenChange: (open: boolean) => void;
}) {
    const { t } = useTranslation('settingsIntegration');
    const { data, isLoading, isError, refetch } = useMetaCapiStatus(instituteId, open);

    const chip = capiChip(data, t);

    return (
        <MyDialog
            heading={t('capi.dialogTitle')}
            open={open}
            onOpenChange={onOpenChange}
            dialogWidth="max-w-3xl"
            footer={
                <MyButton buttonType="secondary" scale="medium" onClick={() => onOpenChange(false)}>
                    {t('capi.close')}
                </MyButton>
            }
        >
            <div className="space-y-5 p-1">
                <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
                    <p className="min-w-0 text-body text-neutral-500">
                        {t('capi.dialogDescription')}
                    </p>
                    {data && (
                        <StatusChip text={chip.text} textSize="text-caption" status={chip.type} />
                    )}
                </div>

                {isLoading && (
                    <div className="space-y-3">
                        <Skeleton className="h-16 w-full" />
                        <Skeleton className="h-40 w-full" />
                    </div>
                )}

                {isError && (
                    <div className="flex flex-col items-center gap-2 py-6 text-center">
                        <p className="text-body text-danger-600">{t('capi.loadError')}</p>
                        <MyButton buttonType="secondary" scale="small" onClick={() => refetch()}>
                            {t('capi.activity.retry')}
                        </MyButton>
                    </div>
                )}

                {data && (
                    <>
                        {data.enabled && data.status === 'TOKEN_INVALID' && data.statusDetail && (
                            <Alert className="border-danger-400 bg-danger-50">
                                <WarningCircle className="size-4 text-danger-600" weight="fill" />
                                <AlertTitle className="text-danger-700">
                                    {t('capi.tokenInvalidTitle')}
                                </AlertTitle>
                                <AlertDescription className="text-body text-neutral-700">
                                    {data.statusDetail}
                                </AlertDescription>
                            </Alert>
                        )}

                        {data.enabled && (
                            <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
                                <Stat
                                    label={t('capi.stats.lastSent')}
                                    value={formatTime(data.lastSentAt)}
                                    compact
                                />
                                <Stat
                                    label={t('capi.stats.sent')}
                                    value={String(data.sentLast7Days)}
                                    tone="success"
                                />
                                <Stat
                                    label={t('capi.stats.failed')}
                                    value={String(data.failedLast7Days)}
                                    tone={data.failedLast7Days > 0 ? 'danger' : undefined}
                                />
                                <Stat
                                    label={t('capi.stats.skipped')}
                                    value={String(data.skippedLast7Days)}
                                />
                            </div>
                        )}

                        <Tabs defaultValue="settings">
                            <TabsList>
                                <TabsTrigger value="settings">
                                    {t('capi.tabs.settings')}
                                </TabsTrigger>
                                <TabsTrigger value="test">{t('capi.tabs.test')}</TabsTrigger>
                                <TabsTrigger value="activity">
                                    {t('capi.tabs.activity')}
                                </TabsTrigger>
                            </TabsList>
                            <TabsContent value="settings" className="pt-4">
                                <SettingsTab instituteId={instituteId} status={data} />
                            </TabsContent>
                            <TabsContent value="test" className="pt-4">
                                <TestTab instituteId={instituteId} status={data} />
                            </TabsContent>
                            <TabsContent value="activity" className="pt-4">
                                <ActivityTab instituteId={instituteId} />
                            </TabsContent>
                        </Tabs>
                    </>
                )}
            </div>
        </MyDialog>
    );
}

function Stat({
    label,
    value,
    tone,
    compact,
}: {
    label: string;
    value: string;
    tone?: 'success' | 'danger';
    /** Smaller text that may wrap, for long values such as a date and time. */
    compact?: boolean;
}) {
    return (
        <div className="rounded-lg border border-neutral-200 p-3">
            <p className="text-caption text-neutral-500">{label}</p>
            <p
                className={cn(
                    'font-semibold text-neutral-700',
                    compact ? 'break-words text-body' : 'truncate text-subtitle',
                    tone === 'success' && 'text-success-600',
                    tone === 'danger' && 'text-danger-600'
                )}
            >
                {value}
            </p>
        </div>
    );
}

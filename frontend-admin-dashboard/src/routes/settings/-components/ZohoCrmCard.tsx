import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { CircleNotch, Phone, PlugsConnected, Warning, WhatsappLogo } from '@phosphor-icons/react';
import { Link } from '@tanstack/react-router';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import {
    AlertDialog,
    AlertDialogAction,
    AlertDialogCancel,
    AlertDialogContent,
    AlertDialogDescription,
    AlertDialogFooter,
    AlertDialogHeader,
    AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { formatRelative } from '@/lib/formatters';
import { cn } from '@/lib/utils';
import { apiKeyErrorMessage } from '../-services/evaluation-api-keys';
import {
    ZOHO_AGENTS_QUERY_KEY,
    ZOHO_CRM_QUERY_KEY,
    ZOHO_FIELDS_QUERY_KEY,
    ZOHO_FLOWS_QUERY_KEY,
    NOT_CONNECTED,
    WHATSAPP_REPLIED,
    completeZohoConnect,
    disconnectZoho,
    fetchZoho,
    fetchZohoAgents,
    fetchZohoFields,
    fetchZohoFlows,
    parseZohoReturn,
    saveZohoSettings,
    startZohoConnect,
    toZohoForm,
    toZohoPayload,
    usedQuestions,
    usesWhatsApp,
    type ZohoCallState,
    type ZohoModule,
    type ZohoSettings,
    type ZohoView,
} from '../-services/zoho-crm';

/** Radix Select items cannot use an empty string. */
const NONE = '__none__';

const STATE_STYLE: Record<ZohoCallState, string> = {
    NEW: 'bg-neutral-100 text-neutral-600',
    CALLING: 'bg-primary-50 text-primary-500',
    CHATTING: 'bg-primary-50 text-primary-500',
    WRITTEN: 'bg-success-50 text-success-600',
    SKIPPED: 'bg-warning-50 text-warning-600',
    FAILED: 'bg-danger-50 text-danger-600',
};

interface PickProps {
    id: string;
    label: string;
    value: string;
    placeholder?: string;
    disabled?: boolean;
    options: { value: string; label: string }[];
    onChange: (value: string) => void;
}

function Pick({ id, label, value, placeholder, disabled, options, onChange }: PickProps) {
    return (
        <div className="min-w-0 space-y-1">
            <Label htmlFor={id}>{label}</Label>
            <Select value={value} onValueChange={onChange} disabled={disabled}>
                <SelectTrigger id={id}>
                    <SelectValue placeholder={placeholder} />
                </SelectTrigger>
                <SelectContent>
                    {options.map((o) => (
                        <SelectItem key={o.value} value={o.value}>
                            {o.label}
                        </SelectItem>
                    ))}
                </SelectContent>
            </Select>
        </div>
    );
}

interface ToggleProps {
    id: string;
    label: string;
    hint: string;
    checked: boolean;
    onChange: (checked: boolean) => void;
}

function Toggle({ id, label, hint, checked, onChange }: ToggleProps) {
    return (
        <div className="flex items-start justify-between gap-4">
            <div className="min-w-0">
                <Label htmlFor={id}>{label}</Label>
                <p className="text-caption text-neutral-500">{hint}</p>
            </div>
            <Switch id={id} checked={checked} onCheckedChange={onChange} />
        </div>
    );
}

/**
 * Settings → AI calling → "Zoho CRM". Connects the institute's Zoho account: new Zoho leads are
 * called by an AI agent and each result is written back to the lead. Renders nothing until the
 * connector is switched on for this institute.
 */
export function ZohoCrmCard() {
    const { t } = useTranslation('settingsAiCalling');
    const queryClient = useQueryClient();
    const instituteId = getCurrentInstituteId() ?? '';
    const queryKey = [ZOHO_CRM_QUERY_KEY, instituteId];
    const [confirmDisconnect, setConfirmDisconnect] = useState(false);

    const viewQuery = useQuery({
        queryKey,
        queryFn: () => fetchZoho(instituteId),
        enabled: Boolean(instituteId),
        refetchInterval: (q) =>
            q.state.data?.auto_call || q.state.data?.wa_new_lead_flow ? 30_000 : false,
        retry: false,
    });
    const view = viewQuery.data;

    const onView = (v: ZohoView) => queryClient.setQueryData(queryKey, v);
    const onFail = (fallback: string) => (err: unknown) =>
        void toast.error(apiKeyErrorMessage(err) ?? t(fallback));

    const connectMutation = useMutation({
        mutationFn: () => startZohoConnect(instituteId),
        onSuccess: (url) => window.location.assign(url),
        onError: onFail('zohoCard.connectFailed'),
    });

    const completeMutation = useMutation({
        mutationFn: (r: { session: string; proof: string }) =>
            completeZohoConnect(instituteId, r.session, r.proof),
        onSuccess: (v) => {
            onView(v);
            toast.success(t('zohoCard.connected'));
        },
        onError: onFail('zohoCard.connectFailed'),
    });

    const disconnectMutation = useMutation({
        mutationFn: () => disconnectZoho(instituteId),
        onSuccess: () => {
            setConfirmDisconnect(false);
            queryClient.removeQueries({ queryKey: [ZOHO_FIELDS_QUERY_KEY, instituteId] });
            void queryClient.invalidateQueries({ queryKey });
            toast.success(t('zohoCard.disconnected'));
        },
        onError: onFail('zohoCard.disconnectFailed'),
    });

    // Back from Zoho's sign-in. The code works once, so it leaves the URL before it is used.
    useEffect(() => {
        const back = parseZohoReturn(window.location.hash);
        if (!back || !instituteId) return;
        window.history.replaceState(
            window.history.state,
            '',
            window.location.pathname + window.location.search
        );
        if (back.kind === 'approved') completeMutation.mutate(back);
        else if (back.reason === 'denied') toast.error(t('zohoCard.errorDenied'));
        else if (back.reason === 'expired') toast.error(t('zohoCard.errorExpired'));
        else toast.error(t('zohoCard.connectFailed'));
        // Once per visit.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [instituteId]);

    if (!view?.available) return null;

    const connected = view.status === 'CONNECTED';
    const connecting = connectMutation.isPending || completeMutation.isPending;

    return (
        <Card>
            <CardHeader className="pb-3">
                <CardTitle className="flex items-center gap-2 text-base">
                    <PlugsConnected className="size-4 text-primary-500" />
                    {t('zohoCard.title')}
                </CardTitle>
                <CardDescription>{t('zohoCard.description')}</CardDescription>
            </CardHeader>
            <CardContent className="space-y-5">
                <div className="flex flex-wrap items-center justify-between gap-3 rounded-md border border-neutral-200 p-3">
                    <p className="min-w-0 text-body text-neutral-700">
                        {connected
                            ? t('zohoCard.connectedTo', { name: view.org_name || 'Zoho CRM' })
                            : view.status === 'RECONNECT'
                              ? t('zohoCard.reconnectNeeded')
                              : t('zohoCard.notConnected')}
                    </p>
                    <div className="flex gap-2">
                        {!connected && (
                            <MyButton
                                type="button"
                                scale="small"
                                disable={connecting}
                                onClick={() => connectMutation.mutate()}
                            >
                                {connecting && <CircleNotch className="size-3.5 animate-spin" />}
                                {t(
                                    view.status === 'RECONNECT'
                                        ? 'zohoCard.reconnect'
                                        : 'zohoCard.connect'
                                )}
                            </MyButton>
                        )}
                        {view.status !== 'NONE' && (
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="small"
                                onClick={() => setConfirmDisconnect(true)}
                            >
                                {t('zohoCard.disconnect')}
                            </MyButton>
                        )}
                    </div>
                </div>

                {view.last_error && (
                    <p className="flex items-start gap-2 rounded-md bg-warning-50 p-3 text-body text-warning-600">
                        <Warning className="mt-0.5 size-4 shrink-0" />
                        {view.last_error}
                    </p>
                )}

                {connected && (
                    <ZohoSettingsForm view={view} instituteId={instituteId} onSaved={onView} />
                )}
                {view.status !== 'NONE' && <RecentCalls view={view} />}
            </CardContent>

            <AlertDialog open={confirmDisconnect} onOpenChange={setConfirmDisconnect}>
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>{t('zohoCard.disconnectTitle')}</AlertDialogTitle>
                        <AlertDialogDescription>
                            {t('zohoCard.disconnectDescription')}
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{t('zohoCard.cancel')}</AlertDialogCancel>
                        <AlertDialogAction
                            disabled={disconnectMutation.isPending}
                            onClick={(e) => {
                                e.preventDefault();
                                disconnectMutation.mutate();
                            }}
                        >
                            {t('zohoCard.disconnect')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </Card>
    );
}

function ZohoSettingsForm({
    view,
    instituteId,
    onSaved,
}: {
    view: ZohoView;
    instituteId: string;
    onSaved: (v: ZohoView) => void;
}) {
    const { t } = useTranslation('settingsAiCalling');
    // Kept apart from the saved view, which refreshes in the background while someone edits.
    const [form, setForm] = useState<ZohoSettings>(() => toZohoForm(view));
    const [limit, setLimit] = useState(String(form.daily_limit));
    const [confirmLive, setConfirmLive] = useState(false);
    const set = (patch: Partial<ZohoSettings>) => setForm((f) => ({ ...f, ...patch }));

    const agentsQuery = useQuery({
        queryKey: [ZOHO_AGENTS_QUERY_KEY, instituteId],
        queryFn: () => fetchZohoAgents(instituteId),
        staleTime: 0,
        retry: false,
    });
    const fieldsQuery = useQuery({
        queryKey: [ZOHO_FIELDS_QUERY_KEY, instituteId, form.module],
        queryFn: () => fetchZohoFields(instituteId, form.module),
        staleTime: 5 * 60_000,
        retry: false,
    });

    const flowsQuery = useQuery({
        queryKey: [ZOHO_FLOWS_QUERY_KEY, instituteId],
        queryFn: () => fetchZohoFlows(instituteId),
        staleTime: 0,
        retry: false,
    });

    const flows = flowsQuery.data ?? [];
    const questions = usedQuestions(form, flows);
    const whatsapp = usesWhatsApp(form);
    const agents = agentsQuery.data ?? [];
    const agent = agents.find((a) => a.id === form.agent_id);
    const fields = fieldsQuery.data ?? [];
    const statuses = fields.find((f) => f.api_name === 'Lead_Status')?.options ?? [];

    const saveMutation = useMutation({
        mutationFn: (body: ZohoSettings) => saveZohoSettings(instituteId, body),
        onSuccess: (v) => {
            onSaved(v);
            const saved = toZohoForm(v);
            setForm(saved);
            setLimit(String(saved.daily_limit));
            setConfirmLive(false);
            toast.success(t('zohoCard.saved'));
        },
        onError: (err: unknown) => {
            setConfirmLive(false);
            toast.error(apiKeyErrorMessage(err) ?? t('zohoCard.saveFailed'));
        },
    });

    const payload = () => ({ ...toZohoPayload(form, agent), daily_limit: Number(limit) });
    const submit = () => {
        const n = Number(limit);
        if (!Number.isInteger(n) || n < 1 || n > 1000) {
            toast.error(t('zohoCard.limitInvalid'));
            return;
        }
        if (form.auto_call && !form.agent_id) {
            toast.error(t('zohoCard.agentRequired'));
            return;
        }
        // Anything that newly reaches real people is confirmed, whether it is calls or messages.
        const calls = form.auto_call && !view.auto_call;
        const messages = whatsapp && !usesWhatsApp(toZohoForm(view));
        const live = (form.auto_call || whatsapp) && !form.test_mode;
        const wasLive = view.test_mode === false && !calls && !messages;
        if (live && !wasLive) setConfirmLive(true);
        else saveMutation.mutate(payload());
    };

    /** The chosen value stays in the list even when Zoho no longer offers it. */
    const withNone = (
        none: string,
        values: { value: string; label: string }[],
        current?: string
    ) => [
        { value: NONE, label: none },
        ...values,
        ...(current && !values.some((v) => v.value === current)
            ? [{ value: current, label: current }]
            : []),
    ];

    /** A flow chosen earlier but switched off since still shows, so it can be changed. */
    const flowOptions = (current?: string | null) => [
        { value: NONE, label: t('zohoCard.noMessage') },
        ...flows.map((f) => ({ value: f.id, label: f.name })),
        ...(current && !flows.some((f) => f.id === current)
            ? [{ value: current, label: t('zohoCard.flowOff') }]
            : []),
    ];

    return (
        <div className="space-y-5">
            <div className="grid gap-4 sm:grid-cols-2">
                <Pick
                    id="zoho-agent"
                    label={t('zohoCard.agent')}
                    placeholder={t('zohoCard.agentPlaceholder')}
                    value={form.agent_id ?? ''}
                    options={agents.map((a) => ({
                        value: a.id,
                        label: a.enabled ? a.name : `${a.name} ${t('zohoCard.agentOff')}`,
                    }))}
                    onChange={(agent_id) => set({ agent_id })}
                />
                <Pick
                    id="zoho-module"
                    label={t('zohoCard.module')}
                    value={form.module}
                    options={[
                        { value: 'Leads', label: t('zohoCard.moduleLeads') },
                        { value: 'Contacts', label: t('zohoCard.moduleContacts') },
                    ]}
                    // The two modules have different fields, so earlier choices do not carry over.
                    onChange={(m) =>
                        m !== form.module &&
                        set({ module: m as ZohoModule, variable_map: {}, wa_answer_map: {} })
                    }
                />
                <div className="space-y-1">
                    <Label htmlFor="zoho-country">{t('zohoCard.countryCode')}</Label>
                    <MyInput
                        id="zoho-country"
                        inputType="text"
                        inputMode="numeric"
                        size="large"
                        className="w-full"
                        input={form.country_code}
                        onChangeFunction={(e) =>
                            set({ country_code: e.target.value.replace(/\D/g, '').slice(0, 3) })
                        }
                    />
                    <p className="text-caption text-neutral-500">{t('zohoCard.countryCodeHint')}</p>
                </div>
                <div className="space-y-1">
                    <Label htmlFor="zoho-limit">{t('zohoCard.dailyLimit')}</Label>
                    <MyInput
                        id="zoho-limit"
                        inputType="text"
                        inputMode="numeric"
                        size="large"
                        className="w-full"
                        input={limit}
                        onChangeFunction={(e) =>
                            setLimit(e.target.value.replace(/\D/g, '').slice(0, 4))
                        }
                    />
                    <p className="text-caption text-neutral-500">{t('zohoCard.dailyLimitHint')}</p>
                </div>
            </div>

            {(agentsQuery.isError || fieldsQuery.isError) && (
                <div className="flex flex-wrap items-center gap-3 rounded-md bg-danger-50 p-3 text-body text-danger-600">
                    {agentsQuery.isError
                        ? t('zohoCard.agentsError')
                        : apiKeyErrorMessage(fieldsQuery.error) ?? t('zohoCard.fieldsError')}
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        onClick={() => {
                            if (agentsQuery.isError) void agentsQuery.refetch();
                            if (fieldsQuery.isError) void fieldsQuery.refetch();
                        }}
                    >
                        {t('zohoCard.retry')}
                    </MyButton>
                </div>
            )}

            {agent && agent.variables.length > 0 && (
                <section className="space-y-3">
                    <div>
                        <h4 className="text-body font-semibold text-neutral-700">
                            {t('zohoCard.variablesTitle')}
                        </h4>
                        <p className="text-caption text-neutral-500">
                            {t('zohoCard.variablesHint')}
                        </p>
                    </div>
                    <div className="grid gap-3 sm:grid-cols-2">
                        {agent.variables.map((v) => (
                            <Pick
                                key={v}
                                id={`zoho-var-${v}`}
                                label={v}
                                value={form.variable_map[v] || NONE}
                                disabled={fieldsQuery.isLoading}
                                options={withNone(
                                    t('zohoCard.notMapped'),
                                    fields.map((f) => ({ value: f.api_name, label: f.label })),
                                    form.variable_map[v]
                                )}
                                onChange={(f) =>
                                    set({
                                        variable_map: {
                                            ...form.variable_map,
                                            [v]: f === NONE ? '' : f,
                                        },
                                    })
                                }
                            />
                        ))}
                    </div>
                </section>
            )}

            <section className="space-y-3">
                <div>
                    <h4 className="flex items-center gap-2 text-body font-semibold text-neutral-700">
                        <WhatsappLogo className="size-4 text-success-600" />
                        {t('zohoCard.whatsappTitle')}
                    </h4>
                    <p className="text-caption text-neutral-500">{t('zohoCard.whatsappHint')}</p>
                </div>
                {flowsQuery.isError && (
                    <div className="flex flex-wrap items-center gap-3 rounded-md bg-danger-50 p-3 text-body text-danger-600">
                        {t('zohoCard.flowsError')}
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            onClick={() => void flowsQuery.refetch()}
                        >
                            {t('zohoCard.retry')}
                        </MyButton>
                    </div>
                )}
                {flowsQuery.isSuccess && flows.length === 0 && !whatsapp ? (
                    <p className="rounded-md border border-neutral-200 p-3 text-body text-neutral-600">
                        {t('zohoCard.flowsEmpty')}{' '}
                        <Link to="/automation/chatbot-flows" className="text-primary-500 underline">
                            {t('zohoCard.flowsOpen')}
                        </Link>
                    </p>
                ) : (
                    <div className="grid gap-3 sm:grid-cols-2">
                        <Pick
                            id="zoho-wa-new"
                            label={t('zohoCard.whatsappNewLead')}
                            value={form.wa_new_lead_flow || NONE}
                            disabled={!flowsQuery.isSuccess}
                            options={flowOptions(form.wa_new_lead_flow)}
                            onChange={(f) => set({ wa_new_lead_flow: f === NONE ? null : f })}
                        />
                        {agent &&
                            [...agent.dispositions, NOT_CONNECTED].map((d) => (
                                <Pick
                                    key={d}
                                    id={`zoho-wa-${d}`}
                                    label={
                                        d === NOT_CONNECTED
                                            ? t('zohoCard.whatsappNotConnected')
                                            : t('zohoCard.whatsappAfter', {
                                                  result: d.replace(/_/g, ' '),
                                              })
                                    }
                                    value={form.wa_result_flows[d] || NONE}
                                    disabled={!flowsQuery.isSuccess}
                                    options={flowOptions(form.wa_result_flows[d])}
                                    onChange={(f) =>
                                        set({
                                            wa_result_flows: {
                                                ...form.wa_result_flows,
                                                [d]: f === NONE ? '' : f,
                                            },
                                        })
                                    }
                                />
                            ))}
                    </div>
                )}
            </section>

            {questions.length > 0 && (
                <section className="space-y-3">
                    <div>
                        <h4 className="text-body font-semibold text-neutral-700">
                            {t('zohoCard.answersTitle')}
                        </h4>
                        <p className="text-caption text-neutral-500">{t('zohoCard.answersHint')}</p>
                    </div>
                    <div className="grid gap-3 sm:grid-cols-2">
                        {questions.map((q) => (
                            <Pick
                                key={q.key}
                                id={`zoho-answer-${q.key}`}
                                label={q.label}
                                value={form.wa_answer_map[q.key] || NONE}
                                disabled={fieldsQuery.isLoading}
                                options={withNone(
                                    t('zohoCard.noteOnly'),
                                    fields.map((f) => ({ value: f.api_name, label: f.label })),
                                    form.wa_answer_map[q.key]
                                )}
                                onChange={(f) =>
                                    set({
                                        wa_answer_map: {
                                            ...form.wa_answer_map,
                                            [q.key]: f === NONE ? '' : f,
                                        },
                                    })
                                }
                            />
                        ))}
                    </div>
                </section>
            )}

            {(agent || whatsapp) && form.module === 'Leads' && (
                <section className="space-y-3">
                    <div>
                        <h4 className="text-body font-semibold text-neutral-700">
                            {t('zohoCard.statusTitle')}
                        </h4>
                        <p className="text-caption text-neutral-500">{t('zohoCard.statusHint')}</p>
                    </div>
                    <div className="grid gap-3 sm:grid-cols-2">
                        {[
                            ...(agent?.dispositions ?? []),
                            ...(whatsapp ? [WHATSAPP_REPLIED] : []),
                        ].map((d) => (
                            <Pick
                                key={d}
                                id={`zoho-status-${d}`}
                                label={
                                    d === WHATSAPP_REPLIED
                                        ? t('zohoCard.whatsappReplied')
                                        : d.replace(/_/g, ' ')
                                }
                                value={form.status_map[d] || NONE}
                                disabled={fieldsQuery.isLoading}
                                options={withNone(
                                    t('zohoCard.noChange'),
                                    statuses.map((s) => ({ value: s, label: s })),
                                    form.status_map[d]
                                )}
                                onChange={(s) =>
                                    set({
                                        status_map: {
                                            ...form.status_map,
                                            [d]: s === NONE ? '' : s,
                                        },
                                    })
                                }
                            />
                        ))}
                    </div>
                </section>
            )}

            <div className="space-y-4">
                <Toggle
                    id="zoho-tasks"
                    label={t('zohoCard.tasks')}
                    hint={t('zohoCard.tasksHint')}
                    checked={form.create_tasks}
                    onChange={(create_tasks) => set({ create_tasks })}
                />
                <Toggle
                    id="zoho-test"
                    label={t('zohoCard.testMode')}
                    hint={t('zohoCard.testModeHint')}
                    checked={form.test_mode}
                    onChange={(test_mode) => set({ test_mode })}
                />
                <Toggle
                    id="zoho-auto"
                    label={t('zohoCard.autoCall')}
                    hint={t('zohoCard.autoCallHint')}
                    checked={form.auto_call}
                    onChange={(auto_call) => set({ auto_call })}
                />
            </div>

            <MyButton
                type="button"
                // Saving before the agents load could not tell which mappings are still in use.
                disable={saveMutation.isPending || !agentsQuery.isSuccess}
                onClick={submit}
            >
                {saveMutation.isPending && <CircleNotch className="size-4 animate-spin" />}
                {t('zohoCard.save')}
            </MyButton>

            <AlertDialog open={confirmLive} onOpenChange={setConfirmLive}>
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>{t('zohoCard.liveTitle')}</AlertDialogTitle>
                        <AlertDialogDescription>
                            {t('zohoCard.liveDescription', { limit })}
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{t('zohoCard.cancel')}</AlertDialogCancel>
                        <AlertDialogAction
                            disabled={saveMutation.isPending}
                            onClick={(e) => {
                                e.preventDefault();
                                saveMutation.mutate(payload());
                            }}
                        >
                            {t('zohoCard.liveConfirm')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </div>
    );
}

function RecentCalls({ view }: { view: ZohoView }) {
    const { t } = useTranslation('settingsAiCalling');
    const recent = view.recent ?? [];
    return (
        <section className="space-y-2">
            <div className="flex flex-wrap items-baseline justify-between gap-2">
                <h4 className="text-body font-semibold text-neutral-700">
                    {t('zohoCard.recentTitle')}
                </h4>
                {view.last_polled_at && (
                    <span className="text-caption text-neutral-500">
                        {t('zohoCard.lastChecked', { when: formatRelative(view.last_polled_at) })}
                    </span>
                )}
            </div>
            {recent.length === 0 ? (
                <p className="text-body text-neutral-500">{t('zohoCard.recentEmpty')}</p>
            ) : (
                <ul className="divide-y divide-neutral-100 rounded-md border border-neutral-200">
                    {recent.map((r) => (
                        <li key={r.id} className="flex items-start justify-between gap-3 p-3">
                            <div className="min-w-0">
                                <p className="flex items-center gap-2 text-body text-neutral-800">
                                    {r.kind === 'WHATSAPP' ? (
                                        <WhatsappLogo
                                            className="size-4 shrink-0 text-success-600"
                                            aria-label={t('zohoCard.whatsappTitle')}
                                        />
                                    ) : (
                                        <Phone
                                            className="size-4 shrink-0 text-neutral-500"
                                            aria-label={t('zohoCard.kindCall')}
                                        />
                                    )}
                                    <span className="truncate">
                                        {r.name || t('zohoCard.unnamed')}
                                    </span>
                                </p>
                                <p className="text-caption text-neutral-500">
                                    {formatRelative(r.created_at)}
                                    {r.reason ? ` · ${r.reason}` : ''}
                                </p>
                            </div>
                            <span
                                className={cn(
                                    'shrink-0 rounded-full px-2 py-0.5 text-xs',
                                    STATE_STYLE[r.state]
                                )}
                            >
                                {t(`zohoCard.state.${r.state}`)}
                            </span>
                        </li>
                    ))}
                </ul>
            )}
        </section>
    );
}

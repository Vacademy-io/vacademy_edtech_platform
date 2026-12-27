/**
 * Payment report automations, opened from the Automate button (and the gear) on Manage Payments.
 *
 * Four numbered steps on one screen — which report, how often, who gets it, and the message — with
 * the choice summed up next to the Create button. Behind it is the ordinary recipe from Settings →
 * Automations (same workflow, same `[auto:…]` marker), so it also shows up, and can be managed,
 * there. Each report type exists once per institute: a second copy would mail everyone twice. A
 * report that is already on lives under "Running", with Send now / Remove.
 */
import { useMemo, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { GET_INSTITUTE_USERS } from '@/constants/urls';
import { getInstituteId } from '@/constants/helper';
import { getUserId } from '@/utils/userDetails';
import {
    createWorkflow,
    deleteWorkflow,
    getActiveWorkflowsQuery,
    triggerWorkflowNow,
    WORKFLOWS_WITH_SCHEDULES_QUERY_KEY,
} from '@/services/workflow-service';
import { buildSampleTemplates } from '@/routes/workflow/create/-components/sample-email-templates';
import {
    AUTOMATION_FEATURES,
    extractRecipeMarker,
    PAYMENT_REPORT_RECIPE_IDS,
    type AutomationRecipe,
} from '@/routes/settings/-components/Automations/automation-recipes';
import {
    buildRecipeWorkflow,
    describeSchedule,
    scheduleShape,
} from '@/routes/settings/-components/Automations/buildRecipeWorkflow';
import { ensureSampleTemplate } from '@/routes/settings/-components/Automations/RecipeConfigureForm';
import { REPORT_COVERS_OPTIONS } from '@/routes/settings/-components/Automations/schedule-model';
import { ReportTimeOption } from '@/routes/settings/-components/Automations/ReportTimeOption';
import {
    ensureDefaultWhatsAppTemplate,
    type DefaultWhatsAppTemplate,
} from '@/routes/settings/-components/Automations/payment-report-whatsapp-default';
import type { TemplateItem } from '@/services/workflow-service';
import {
    ScheduleFields,
    timezoneOptions,
    type ScheduleFieldsValue,
} from '@/routes/settings/-components/Automations/ScheduleFields';
import {
    buildWhatsApp,
    defaultMapping,
} from '@/routes/settings/-components/Automations/payment-report-whatsapp';
import {
    PaymentReportRecipients,
    type Channel,
    type TeamMember,
} from './PaymentReportRecipients';
import { PaymentReportEmailTemplate, useEmailTemplateNames } from './PaymentReportEmailTemplate';
import {
    PaymentReportWhatsApp,
    templatePlaceholders,
    useApprovedWhatsAppTemplates,
    useWhatsAppConnection,
    WhatsAppNotConnected,
} from './PaymentReportWhatsApp';
import { EmailDeliveryFields } from '@/components/messaging/EmailDeliveryFields';
import { DEFAULT_EMAIL_DELIVERY, withEmailDelivery } from '@/lib/messaging/email-delivery';

/** Roles whose members can be offered as recipients. */
const TEAM_ROLES = ['ADMIN', 'TEACHER', 'COUNSELLOR'];
const TEAM_PAGE_SIZE = 500;
/** 10 pages x 500: far beyond any institute, and a hard stop against a runaway loop. */
const TEAM_MAX_PAGES = 10;

async function fetchTeamMembers(instituteId: string): Promise<TeamMember[]> {
    const all: TeamMember[] = [];
    for (let page = 0; page < TEAM_MAX_PAGES; page++) {
        const response = await authenticatedAxiosInstance({
            method: 'POST',
            url: GET_INSTITUTE_USERS,
            params: { instituteId, pageNumber: page, pageSize: TEAM_PAGE_SIZE },
            data: { roles: TEAM_ROLES, status: ['ACTIVE'] },
        });
        const raw: Array<Record<string, unknown>> = Array.isArray(response.data)
            ? response.data
            : (response.data?.content ?? []);
        for (const u of raw) {
            all.push({
                id: String(u.id),
                name: (u.full_name as string) || (u.email as string) || 'Unnamed',
                email: (u.email as string) || null,
                mobile: (u.mobile_number as string) || null,
                roles: (
                    (u.roles as Array<{ role_name?: string; status?: string }> | undefined) ?? []
                )
                    .filter((r) => r.status === 'ACTIVE' && r.role_name)
                    .map((r) => r.role_name as string),
            });
        }
        if (raw.length < TEAM_PAGE_SIZE) break;
    }
    // The same person can come back once per role page; keep one row each.
    return Array.from(new Map(all.map((m) => [m.id, m])).values());
}

/** The payment-report recipes, in the order they are offered. */
function paymentReportRecipes(): AutomationRecipe[] {
    const feature = AUTOMATION_FEATURES.find((f) => f.id === 'admin_payment_reports');
    return (feature?.recipes ?? []).filter((r) => PAYMENT_REPORT_RECIPE_IDS.includes(r.id));
}

/** Drops the "On the schedule you pick, the admin team gets" lead-in the recipe text starts with. */
function shortText(text: string): string {
    const t = text.replace(/^On the schedule you pick, (the admin team )?(gets )?/i, '').replace(/\.$/, '');
    return t.charAt(0).toUpperCase() + t.slice(1);
}

/** A template we just created, in the shape the picker lists (it may still be waiting for Meta). */
function toTemplateItem(t: DefaultWhatsAppTemplate): TemplateItem {
    return {
        id: `generated:${t.name}`,
        name: t.name,
        content: t.body,
        status: t.status,
        type: 'WHATSAPP',
        dynamic_parameters: JSON.stringify(t.labels),
    };
}

function initialSchedule(recipe: AutomationRecipe | undefined, timezone: string): ScheduleFieldsValue {
    return {
        frequency: recipe?.defaultFrequency ?? 'monthly',
        hour: 9,
        dayOfWeek: 'MON',
        dayOfMonth: 1,
        month: 1,
        dailyCovers: 'PREVIOUS_DAY',
        everyDays: 15,
        timezone,
        covers: 'AUTO',
    };
}

function Step({ n, title, children }: { n: number; title: string; children: React.ReactNode }) {
    return (
        <section className="flex flex-col gap-2">
            <h3 className="flex items-center gap-2 text-subtitle font-semibold text-neutral-800">
                <span className="flex size-6 shrink-0 items-center justify-center rounded-full bg-primary-500 text-2xs font-semibold text-white">
                    {n}
                </span>
                {title}
            </h3>
            <div className="flex flex-col gap-3 sm:pl-8">{children}</div>
        </section>
    );
}

interface Props {
    open: boolean;
    onOpenChange: (open: boolean) => void;
}

export function MonthlyPaymentReportDialog({ open, onOpenChange }: Props) {
    const { t: tSample } = useTranslation('workflowSampleEmailTemplates');
    const queryClient = useQueryClient();
    const instituteId = getInstituteId() ?? '';
    const recipes = useMemo(paymentReportRecipes, []);
    const zones = useMemo(timezoneOptions, []);

    const [tab, setTab] = useState<'setup' | 'running'>('setup');

    const { data: workflows = [], isLoading: workflowsLoading } = useQuery({
        ...getActiveWorkflowsQuery(instituteId),
        enabled: open && !!instituteId,
    });
    /** recipeId → the workflow already running it. */
    const existing = useMemo(() => {
        const map = new Map<string, (typeof workflows)[number]>();
        for (const wf of workflows) {
            const id = extractRecipeMarker(wf.description);
            if (id && PAYMENT_REPORT_RECIPE_IDS.includes(id) && !map.has(id)) map.set(id, wf);
        }
        return map;
    }, [workflows]);
    const runningIds = useMemo(() => new Set(existing.keys()), [existing]);
    const running = recipes.filter((r) => existing.has(r.id));

    const available = recipes.filter((r) => !existing.has(r.id));
    const [chosenId, setChosenId] = useState<string | null>(null);
    // Falls back to the first report still free if the chosen one was just created.
    const recipe = available.find((r) => r.id === chosenId) ?? available[0];

    // Each report keeps its own edits, so switching reports starts the next one on its natural
    // rhythm (failed payments daily, instalments due weekly…) instead of inheriting the last pick.
    const [overrides, setOverrides] = useState<Record<string, Partial<ScheduleFieldsValue>>>({});
    // Payments list: show the time with each date (ticked by default) or the date only.
    const [includeTime, setIncludeTime] = useState(true);
    const schedule: ScheduleFieldsValue = {
        ...initialSchedule(recipe, zones[0] ?? 'Asia/Kolkata'),
        ...(recipe ? (overrides[recipe.id] ?? {}) : {}),
    };
    const scheduleAnswers = {
        frequency: schedule.frequency,
        timeOfDay: `${String(schedule.hour).padStart(2, '0')}:00`,
        dayOfWeek: schedule.dayOfWeek,
        dayOfMonth: schedule.dayOfMonth,
        month: schedule.month,
        dailyCovers: schedule.dailyCovers,
        everyDays: schedule.everyDays,
        timezone: schedule.timezone,
        covers: schedule.covers,
    };
    const shape = scheduleShape(scheduleAnswers);
    const scheduleText = describeSchedule(
        shape.cron_expression,
        shape.schedule_type,
        shape.interval_minutes
    );

    const coversText =
        recipe?.id !== 'admin_payment_report_due' &&
        schedule.frequency !== 'daily' &&
        schedule.covers !== 'AUTO'
            ? `covers ${(REPORT_COVERS_OPTIONS.find((o) => o.value === schedule.covers)?.label ?? '').toLowerCase()}`
            : '';

    const { data: team = [], isLoading: teamLoading } = useQuery({
        queryKey: ['payment-report-team', instituteId],
        queryFn: () => fetchTeamMembers(instituteId),
        enabled: open && !!instituteId && !!recipe,
        staleTime: 5 * 60 * 1000,
    });

    // Email: null = "not touched yet", so every ADMIN with an email is ticked by default.
    // WhatsApp starts empty: it needs a connected provider and an approved template.
    const [emailPicked, setEmailPicked] = useState<Set<string> | null>(null);
    const [waPicked, setWaPicked] = useState<Set<string>>(new Set());
    const [busy, setBusy] = useState<string | null>(null);
    const [confirmRemove, setConfirmRemove] = useState<string | null>(null);

    const emailIds = useMemo(
        () =>
            emailPicked ??
            new Set(team.filter((m) => m.email && m.roles.includes('ADMIN')).map((m) => m.id)),
        [emailPicked, team]
    );

    const toggle = (channel: Channel, id: string) => {
        const flip = (from: Set<string>) => {
            const next = new Set(from);
            if (next.has(id)) next.delete(id);
            else next.add(id);
            return next;
        };
        if (channel === 'email') setEmailPicked(flip(emailIds));
        else setWaPicked(flip(waPicked));
    };

    const toggleMany = (channel: Channel, on: boolean, ids: string[]) => {
        const next = new Set(channel === 'email' ? emailIds : waPicked);
        for (const id of ids) {
            if (on) next.add(id);
            else next.delete(id);
        }
        if (channel === 'email') setEmailPicked(next);
        else setWaPicked(next);
    };

    // WhatsApp: a connected provider, then an approved template and what fills each blank. The
    // blanks start from the report's suggested wording and stay editable; the automation is only
    // built once every blank has a value.
    const waConnection = useWhatsAppConnection(open);
    const whatsappAvailable = waConnection === 'connected' || waConnection === 'unknown';
    const wantsWhatsApp = waPicked.size > 0 && whatsappAvailable;
    const { data: approvedWaTemplates = [], isLoading: waLoading, refetch: refetchWa } =
        useApprovedWhatsAppTemplates(instituteId, open && wantsWhatsApp);
    // Defaults generated in this dialog, by template name: listed even while Meta has not approved
    // them yet, so the automation can be saved straight away.
    const [waGenerated, setWaGenerated] = useState<Record<string, DefaultWhatsAppTemplate>>({});
    const generatedForReport = recipe?.whatsappSuggestion
        ? waGenerated[recipe.whatsappSuggestion.name]
        : undefined;
    const waTemplates =
        generatedForReport && !approvedWaTemplates.some((t) => t.name === generatedForReport.name)
            ? [...approvedWaTemplates, toTemplateItem(generatedForReport)]
            : approvedWaTemplates;
    const [generatingWa, setGeneratingWa] = useState(false);
    const [waTemplateName, setWaTemplateName] = useState('');
    const [waOverrides, setWaOverrides] = useState<Record<string, string>>({});
    const waTemplate = waTemplates.find((t) => t.name === waTemplateName);
    const { keys: waKeys, labels: waLabels } = templatePlaceholders(waTemplate);
    const waMapping = {
        ...defaultMapping(waKeys, recipe?.whatsappSuggestion?.order ?? []),
        ...waOverrides,
    };
    const whatsapp = wantsWhatsApp
        ? buildWhatsApp({
            templateName: waTemplate?.name,
            placeholders: waKeys,
            mapping: waMapping,
            labels: waLabels,
            userIds: Array.from(waPicked),
            roles: Array.from(
                new Set(team.filter((m) => waPicked.has(m.id)).flatMap((m) => m.roles))
            ).filter((r) => TEAM_ROLES.includes(r)),
        })
        : null;

    // Email: '' = the ready-made default for this report, otherwise an existing template.
    const [emailTemplate, setEmailTemplate] = useState('');
    const [delivery, setDelivery] = useState(DEFAULT_EMAIL_DELIVERY);
    const { data: emailTemplates = [], isLoading: emailTemplatesLoading } = useEmailTemplateNames(
        open && emailIds.size > 0
    );
    const sampleTemplate = recipe
        ? buildSampleTemplates(tSample)[recipe.defaultSampleTemplateKey ?? recipe.id]
        : undefined;

    const [generatingEmail, setGeneratingEmail] = useState(false);
    const handleGenerateEmail = async () => {
        if (!recipe) return;
        setGeneratingEmail(true);
        try {
            const name = await ensureSampleTemplate(
                recipe.defaultSampleTemplateKey ?? recipe.id,
                buildSampleTemplates(tSample)
            );
            await queryClient.invalidateQueries({ queryKey: ['wizard-email-templates'] });
            if (name) toast.success(`“${name}” is in your email templates.`);
            else toast.error('Could not add the email template.');
        } catch {
            toast.error('Could not add the email template.');
        } finally {
            setGeneratingEmail(false);
        }
    };

    const handleGenerateWhatsApp = async () => {
        const suggestion = recipe?.whatsappSuggestion;
        if (!suggestion || !instituteId) return;
        setGeneratingWa(true);
        try {
            const result = await ensureDefaultWhatsAppTemplate(instituteId, suggestion);
            setWaGenerated((g) => ({ ...g, [result.name]: result }));
            setWaTemplateName(result.name);
            setWaOverrides({});
            await refetchWa();
            toast.success(
                result.status.toUpperCase() === 'APPROVED'
                    ? `“${result.name}” is ready to use.`
                    : result.created
                      ? `“${result.name}” was sent to Meta for approval.`
                      : `“${result.name}” is already in your templates (${result.status.toLowerCase()}).`
            );
        } catch (err) {
            toast.error(
                err instanceof Error ? err.message : 'Could not create the WhatsApp template.'
            );
        } finally {
            setGeneratingWa(false);
        }
    };

    const canCreate =
        !!recipe && (emailIds.size > 0 || wantsWhatsApp) && (!wantsWhatsApp || whatsapp !== null);

    const refreshList = () =>
        queryClient.invalidateQueries({
            queryKey: [WORKFLOWS_WITH_SCHEDULES_QUERY_KEY],
            refetchType: 'all',
        });

    const handleCreate = async () => {
        if (!recipe || !instituteId || !canCreate) return;
        setBusy('create');
        try {
            // The ready-made email template is only needed when someone is ticked for email.
            let templateName: string | undefined;
            if (emailIds.size > 0) {
                templateName =
                    emailTemplate ||
                    (await ensureSampleTemplate(
                        recipe.defaultSampleTemplateKey ?? recipe.id,
                        buildSampleTemplates(tSample)
                    )) ||
                    undefined;
                if (!templateName) {
                    toast.error('Could not set up the email template. Please try again.');
                    return;
                }
            }
            const chosen = team.filter((m) => emailIds.has(m.id));
            const dto = buildRecipeWorkflow(
                recipe,
                {
                    templateName,
                    schedule: scheduleAnswers,
                    recipientUserIds: chosen.map((m) => m.id),
                    recipientRoles: Array.from(new Set(chosen.flatMap((m) => m.roles))).filter(
                        (r) => TEAM_ROLES.includes(r)
                    ),
                    ...(whatsapp ? { whatsapp } : {}),
                    ...(recipe.reportTimeChoice ? { includeTime } : {}),
                },
                instituteId
            );
            await createWorkflow(
                { ...dto, nodes: withEmailDelivery(dto.nodes, delivery) },
                getUserId()
            );
            await refreshList();
            setChosenId(null);
            setWaOverrides({});
            setWaTemplateName('');
            setEmailTemplate('');
            setDelivery(DEFAULT_EMAIL_DELIVERY);
            setIncludeTime(true);
            toast.success(`${recipe.label} is on.`);
            setTab('running');
        } catch (err) {
            toast.error(err instanceof Error ? err.message : 'Could not create the automation.');
        } finally {
            setBusy(null);
        }
    };

    const handleSendNow = async (recipeId: string, workflowId: string) => {
        setBusy(`send:${recipeId}`);
        try {
            await triggerWorkflowNow(workflowId);
            toast.success('Sent. The team will get the report in a few minutes.');
        } catch (err) {
            toast.error(err instanceof Error ? err.message : 'Could not send the report.');
        } finally {
            setBusy(null);
        }
    };

    const handleRemove = async (recipeId: string, workflowId: string) => {
        setBusy(`remove:${recipeId}`);
        try {
            await deleteWorkflow(workflowId);
            await refreshList();
            setConfirmRemove(null);
            toast.success('Report removed.');
        } catch (err) {
            toast.error(err instanceof Error ? err.message : 'Could not remove the automation.');
        } finally {
            setBusy(null);
        }
    };

    const tabButton = (id: 'setup' | 'running', label: string) => (
        <button
            type="button"
            onClick={() => setTab(id)}
            className={cn(
                'flex-1 rounded-md px-3 py-1.5 text-caption font-semibold transition-colors sm:flex-none',
                tab === id
                    ? 'bg-white text-primary-600 shadow-sm'
                    : 'text-neutral-600 hover:text-neutral-800'
            )}
        >
            {label}
        </button>
    );

    return (
        <Dialog open={open} onOpenChange={onOpenChange}>
            <DialogContent className="flex max-h-screen w-full max-w-3xl flex-col gap-0 overflow-hidden p-0">
                <DialogHeader className="px-4 pb-3 pt-5 sm:px-6">
                    <DialogTitle>Automatic payment reports</DialogTitle>
                    <DialogDescription>
                        Mail or message your team payment numbers on a schedule, with download
                        links for the invoices and the payments list.
                    </DialogDescription>
                    <div className="mt-3 flex gap-1 rounded-lg bg-neutral-100 p-1 sm:w-fit">
                        {tabButton('setup', 'Set up a report')}
                        {tabButton('running', `Running (${running.length})`)}
                    </div>
                </DialogHeader>

                <div className="flex-1 overflow-y-auto border-t border-neutral-200 px-4 py-4 sm:px-6">
                    {workflowsLoading ? (
                        <p className="py-8 text-center text-caption text-neutral-500">Loading…</p>
                    ) : tab === 'running' ? (
                        <div className="flex flex-col gap-3">
                            {running.length === 0 ? (
                                <div className="flex flex-col items-center gap-3 rounded-lg bg-neutral-50 p-6 text-center">
                                    <p className="text-caption text-neutral-500">
                                        No report is running yet.
                                    </p>
                                    <MyButton
                                        buttonType="primary"
                                        scale="medium"
                                        onClick={() => setTab('setup')}
                                    >
                                        Set up a report
                                    </MyButton>
                                </div>
                            ) : (
                                running.map((r) => {
                                    const wf = existing.get(r.id)!;
                                    const sch = wf.schedules?.[0];
                                    return (
                                        <div
                                            key={r.id}
                                            className="rounded-lg border border-success-200 bg-success-50 p-3"
                                        >
                                            <p className="text-subtitle font-semibold text-success-700">
                                                {r.icon} {r.label}
                                            </p>
                                            <p className="mt-0.5 text-caption text-success-700">
                                                Sent{' '}
                                                {sch
                                                    ? describeSchedule(
                                                        sch.cron_expression,
                                                        sch.schedule_type,
                                                        sch.interval_minutes
                                                    )
                                                    : 'on its schedule'}
                                                {sch?.timezone ? ` (${sch.timezone})` : ''}.
                                            </p>
                                            {sch?.next_run_at && (
                                                <p className="text-2xs text-success-700">
                                                    Next send:{' '}
                                                    {new Date(sch.next_run_at).toLocaleString()}
                                                </p>
                                            )}
                                            {confirmRemove === r.id ? (
                                                <div className="mt-2 flex flex-wrap items-center gap-2">
                                                    <span className="text-caption text-danger-600">
                                                        Remove it? The team stops getting this
                                                        report.
                                                    </span>
                                                    <MyButton
                                                        buttonType="secondary"
                                                        scale="small"
                                                        onClick={() => setConfirmRemove(null)}
                                                        disable={busy !== null}
                                                    >
                                                        Keep it
                                                    </MyButton>
                                                    <MyButton
                                                        buttonType="primary"
                                                        scale="small"
                                                        onClick={() => void handleRemove(r.id, wf.id)}
                                                        disable={busy !== null}
                                                    >
                                                        {busy === `remove:${r.id}`
                                                            ? 'Removing…'
                                                            : 'Yes, remove'}
                                                    </MyButton>
                                                </div>
                                            ) : (
                                                <div className="mt-2 flex gap-2">
                                                    <MyButton
                                                        buttonType="secondary"
                                                        scale="small"
                                                        onClick={() => setConfirmRemove(r.id)}
                                                        disable={busy !== null}
                                                    >
                                                        Remove
                                                    </MyButton>
                                                    <MyButton
                                                        buttonType="secondary"
                                                        scale="small"
                                                        onClick={() =>
                                                            void handleSendNow(r.id, wf.id)
                                                        }
                                                        disable={busy !== null}
                                                    >
                                                        {busy === `send:${r.id}`
                                                            ? 'Sending…'
                                                            : 'Send now'}
                                                    </MyButton>
                                                </div>
                                            )}
                                        </div>
                                    );
                                })
                            )}
                            {running.length > 0 && (
                                <p className="text-2xs text-neutral-400">
                                    To change who gets a report or when, remove it and set it up
                                    again. These are also listed under Settings → Automations →
                                    Payment Reports.
                                </p>
                            )}
                        </div>
                    ) : !recipe ? (
                        <p className="rounded-md bg-neutral-50 p-4 text-center text-caption text-neutral-500">
                            Every payment report is already running. See the Running tab.
                        </p>
                    ) : (
                        <div className="flex flex-col gap-6">
                            <Step n={1} title="Which report?">
                                <select
                                    className="w-full rounded-md border border-neutral-300 bg-white px-2 py-1.5 text-sm shadow-sm"
                                    value={recipe.id}
                                    onChange={(e) => setChosenId(e.target.value)}
                                    aria-label="Report"
                                >
                                    {recipes.map((r) => (
                                        <option key={r.id} value={r.id} disabled={runningIds.has(r.id)}>
                                            {r.icon} {r.label}
                                            {runningIds.has(r.id) ? ' (already running)' : ''}
                                        </option>
                                    ))}
                                </select>
                                <p className="text-2xs text-neutral-500">{shortText(recipe.whatHappens)}</p>
                                {recipe.reportTimeChoice && (
                                    <ReportTimeOption
                                        checked={includeTime}
                                        onChange={setIncludeTime}
                                        disabled={busy !== null}
                                    />
                                )}
                            </Step>

                            <Step n={2} title="How often?">
                                <ScheduleFields
                                    value={schedule}
                                    onChange={(patch) =>
                                        setOverrides((o) => ({
                                            ...o,
                                            [recipe.id]: { ...o[recipe.id], ...patch },
                                        }))
                                    }
                                    frequencies={recipe.frequencies ?? ['monthly']}
                                    showDailyCovers={recipe.dailyCoverChoice}
                                    showCovers={recipe.id !== 'admin_payment_report_due'}
                                    showTimezone
                                    hideLabel
                                    hideCoverText={recipe.id === 'admin_payment_report_due'}
                                    coverTextOverride={
                                        recipe.id === 'admin_payment_report_due'
                                            ? 'Each mail shows what is overdue and what falls due soon on the day it is sent.'
                                            : undefined
                                    }
                                />
                            </Step>

                            <Step n={3} title="Who gets it?">
                                <PaymentReportRecipients
                                    team={team}
                                    loading={teamLoading}
                                    emailIds={emailIds}
                                    whatsappIds={waPicked}
                                    whatsappAvailable={whatsappAvailable}
                                    onToggle={toggle}
                                    onToggleMany={toggleMany}
                                />
                                {waConnection === 'missing' && recipe.whatsappSuggestion && (
                                    <WhatsAppNotConnected
                                        suggestion={recipe.whatsappSuggestion}
                                        onNavigate={() => onOpenChange(false)}
                                    />
                                )}
                            </Step>

                            <Step n={4} title="The message">
                                {emailIds.size === 0 && !wantsWhatsApp && (
                                    <p className="rounded-md bg-neutral-50 p-3 text-caption text-neutral-500">
                                        Tick at least one person above, then choose what they
                                        receive here.
                                    </p>
                                )}
                                {emailIds.size > 0 && (
                                    <EmailDeliveryFields
                                        value={delivery}
                                        onChange={(patch) =>
                                            setDelivery((prev) => ({ ...prev, ...patch }))
                                        }
                                        copies
                                        copiesHint="They get a copy of each email this report sends."
                                    />
                                )}
                                {emailIds.size > 0 && (
                                    <PaymentReportEmailTemplate
                                        sample={sampleTemplate}
                                        existing={emailTemplates}
                                        loading={emailTemplatesLoading}
                                        value={emailTemplate}
                                        onChange={setEmailTemplate}
                                        reportTitle={recipe.label.replace(/ report.*$/i, '')}
                                        downloads={
                                            recipe.id === 'admin_payment_report_due'
                                                ? 'due'
                                                : recipe.id === 'admin_monthly_payment_export' ||
                                                    recipe.id === 'admin_payment_report_paid'
                                                  ? 'zip'
                                                  : 'list'
                                        }
                                        onGenerate={() => void handleGenerateEmail()}
                                        generating={generatingEmail}
                                    />
                                )}
                                {wantsWhatsApp && recipe.whatsappSuggestion && (
                                    <PaymentReportWhatsApp
                                        suggestion={recipe.whatsappSuggestion}
                                        templates={waTemplates}
                                        loading={waLoading}
                                        onRefresh={() => void refetchWa()}
                                        templateName={waTemplateName}
                                        onTemplateChange={(name) => {
                                            setWaTemplateName(name);
                                            setWaOverrides({});
                                        }}
                                        mapping={waMapping}
                                        onMappingChange={(k, v) =>
                                            setWaOverrides((o) => ({ ...o, [k]: v }))
                                        }
                                        onGenerate={() => void handleGenerateWhatsApp()}
                                        generating={generatingWa}
                                    />
                                )}
                            </Step>
                        </div>
                    )}
                </div>

                {tab === 'setup' && recipe && !workflowsLoading && (
                    <div className="flex flex-col gap-2 border-t border-neutral-200 bg-white px-4 py-3 sm:flex-row sm:items-center sm:justify-between sm:px-6">
                        <p className="text-2xs text-neutral-500">
                            <span className="font-semibold text-neutral-700">{recipe.label}</span>
                            {' · '}
                            {scheduleText}
                            {coversText ? ` · ${coversText}` : ''}
                            {' · '}
                            {emailIds.size} email, {waPicked.size} WhatsApp
                        </p>
                        <div className="flex gap-2">
                            <MyButton
                                buttonType="secondary"
                                scale="medium"
                                onClick={() => onOpenChange(false)}
                                disable={busy !== null}
                            >
                                Close
                            </MyButton>
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                onClick={() => void handleCreate()}
                                disable={busy !== null || !canCreate}
                            >
                                {busy === 'create' ? 'Creating…' : 'Create automation'}
                            </MyButton>
                        </div>
                    </div>
                )}
            </DialogContent>
        </Dialog>
    );
}

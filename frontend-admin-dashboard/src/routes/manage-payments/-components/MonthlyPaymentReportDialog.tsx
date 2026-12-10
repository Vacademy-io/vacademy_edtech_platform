/**
 * Payment report automations, opened from the gear on Manage Payments.
 *
 * The admin picks a report (payments summary, paid, failed, pending, abandoned checkouts,
 * instalments due), how often it goes out (daily to yearly), who in the team gets it, and the
 * timezone — then presses Create. Behind that it is the ordinary recipe from Settings →
 * Automations (same workflow, same `[auto:…]` marker), so it also shows up — and can be managed —
 * there. Each report type exists once per institute: a second copy would mail everyone twice. A
 * report that is already on is listed with Send now / Remove instead of being offered again.
 */
import { useMemo, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Label } from '@/components/ui/label';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogFooter,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { MyButton } from '@/components/design-system/button';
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
    describeCron,
} from '@/routes/settings/-components/Automations/buildRecipeWorkflow';
import { ensureSampleTemplate } from '@/routes/settings/-components/Automations/RecipeConfigureForm';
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
import {
    PaymentReportWhatsApp,
    templatePlaceholders,
    useApprovedWhatsAppTemplates,
} from './PaymentReportWhatsApp';

/** Roles whose members can be offered as recipients. */
const TEAM_ROLES = ['ADMIN', 'TEACHER', 'COUNSELLOR'];

async function fetchTeamMembers(instituteId: string): Promise<TeamMember[]> {
    const response = await authenticatedAxiosInstance({
        method: 'POST',
        url: GET_INSTITUTE_USERS,
        params: { instituteId, pageNumber: 0, pageSize: 500 },
        data: { roles: TEAM_ROLES, status: ['ACTIVE'] },
    });
    const raw: Array<Record<string, unknown>> = Array.isArray(response.data)
        ? response.data
        : (response.data?.content ?? []);
    return raw.map((u) => ({
        id: String(u.id),
        name: (u.full_name as string) || (u.email as string) || 'Unnamed',
        email: (u.email as string) || null,
        mobile: (u.mobile_number as string) || null,
        roles: ((u.roles as Array<{ role_name?: string; status?: string }> | undefined) ?? [])
            .filter((r) => r.status === 'ACTIVE' && r.role_name)
            .map((r) => r.role_name as string),
    }));
}

/** The payment-report recipes, in the order they are offered. */
function paymentReportRecipes(): AutomationRecipe[] {
    const feature = AUTOMATION_FEATURES.find((f) => f.id === 'admin_payment_reports');
    return (feature?.recipes ?? []).filter((r) => PAYMENT_REPORT_RECIPE_IDS.includes(r.id));
}

function initialSchedule(recipe: AutomationRecipe | undefined, timezone: string): ScheduleFieldsValue {
    return {
        frequency: recipe?.defaultFrequency ?? 'monthly',
        hour: 9,
        dayOfWeek: 'MON',
        dayOfMonth: 1,
        month: 1,
        dailyCovers: 'PREVIOUS_DAY',
        timezone,
    };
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

    const available = recipes.filter((r) => !existing.has(r.id));
    const [chosenId, setChosenId] = useState<string | null>(null);
    // Falls back to the first report still free if the chosen one was just created.
    const recipe = available.find((r) => r.id === chosenId) ?? available[0];

    // Each report keeps its own edits, so switching reports starts the next one on its natural
    // rhythm (failed payments daily, instalments due weekly…) instead of inheriting the last pick.
    const [overrides, setOverrides] = useState<Record<string, Partial<ScheduleFieldsValue>>>({});
    const schedule: ScheduleFieldsValue = {
        ...initialSchedule(recipe, zones[0] ?? 'Asia/Kolkata'),
        ...(recipe ? (overrides[recipe.id] ?? {}) : {}),
    };

    const { data: team = [], isLoading: teamLoading } = useQuery({
        queryKey: ['payment-report-team', instituteId],
        queryFn: () => fetchTeamMembers(instituteId),
        enabled: open && !!instituteId && !!recipe,
        staleTime: 5 * 60 * 1000,
    });

    // Email: null = "not touched yet", so every ADMIN with an email is ticked by default.
    // WhatsApp starts empty: it needs an approved template, so it is opt-in.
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

    const toggleAll = (channel: Channel, on: boolean) => {
        const ids = team
            .filter((m) => (channel === 'email' ? !!m.email : !!m.mobile))
            .map((m) => m.id);
        const set = on ? new Set(ids) : new Set<string>();
        if (channel === 'email') setEmailPicked(set);
        else setWaPicked(set);
    };

    // WhatsApp template + what fills each blank. The mapping starts from the report's suggested
    // wording and stays editable; the automation is only built once every blank has a value.
    const wantsWhatsApp = waPicked.size > 0;
    const { data: waTemplates = [], isLoading: waLoading, refetch: refetchWa } =
        useApprovedWhatsAppTemplates(instituteId, open && wantsWhatsApp);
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
                const sampleTemplates = buildSampleTemplates(tSample);
                templateName =
                    (await ensureSampleTemplate(
                        recipe.defaultSampleTemplateKey ?? recipe.id,
                        sampleTemplates
                    )) ?? undefined;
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
                    schedule: {
                        frequency: schedule.frequency,
                        timeOfDay: `${String(schedule.hour).padStart(2, '0')}:00`,
                        dayOfWeek: schedule.dayOfWeek,
                        dayOfMonth: schedule.dayOfMonth,
                        month: schedule.month,
                        dailyCovers: schedule.dailyCovers,
                        timezone: schedule.timezone,
                    },
                    recipientUserIds: chosen.map((m) => m.id),
                    recipientRoles: Array.from(new Set(chosen.flatMap((m) => m.roles))).filter(
                        (r) => TEAM_ROLES.includes(r)
                    ),
                    ...(whatsapp ? { whatsapp } : {}),
                },
                instituteId
            );
            await createWorkflow(dto, getUserId());
            await refreshList();
            setChosenId(null);
            setWaOverrides({});
            setWaTemplateName('');
            toast.success(`${recipe.label} is on.`);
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

    const running = recipes.filter((r) => existing.has(r.id));

    return (
        <Dialog open={open} onOpenChange={onOpenChange}>
            <DialogContent className="max-h-screen max-w-xl overflow-y-auto">
                <DialogHeader>
                    <DialogTitle>Payment reports</DialogTitle>
                    <DialogDescription>
                        Mail your team payment numbers on a schedule, with download links for the
                        Invoices ZIP and the payments list. Pick a report, how often, and who
                        gets it.
                    </DialogDescription>
                </DialogHeader>

                {workflowsLoading ? (
                    <p className="py-6 text-center text-caption text-neutral-500">Loading…</p>
                ) : (
                    <div className="flex flex-col gap-4">
                        {running.length > 0 && (
                            <div className="flex flex-col gap-2">
                                <Label className="text-xs font-medium text-neutral-700">
                                    Already on
                                </Label>
                                {running.map((r) => {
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
                                                Sent {sch ? describeCron(sch.cron_expression) : 'on its schedule'}
                                                {sch?.timezone ? ` (${sch.timezone})` : ''}.
                                            </p>
                                            {sch?.next_run_at && (
                                                <p className="text-2xs text-success-700">
                                                    Next send: {new Date(sch.next_run_at).toLocaleString()}
                                                </p>
                                            )}
                                            {confirmRemove === r.id ? (
                                                <div className="mt-2 flex flex-wrap items-center gap-2">
                                                    <span className="text-caption text-danger-600">
                                                        Remove it? The team stops getting this report.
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
                                                        {busy === `remove:${r.id}` ? 'Removing…' : 'Yes, remove'}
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
                                                        onClick={() => void handleSendNow(r.id, wf.id)}
                                                        disable={busy !== null}
                                                    >
                                                        {busy === `send:${r.id}` ? 'Sending…' : 'Send now'}
                                                    </MyButton>
                                                </div>
                                            )}
                                        </div>
                                    );
                                })}
                                <p className="text-2xs text-neutral-400">
                                    To change who gets a report or when, remove it and add it again.
                                    These are also listed under Settings → Automations → Payment
                                    Reports.
                                </p>
                            </div>
                        )}

                        {!recipe ? (
                            <p className="rounded-md bg-neutral-50 p-3 text-caption text-neutral-500">
                                Every payment report is already on.
                            </p>
                        ) : (
                            <div className="flex flex-col gap-4">
                                <div className="flex flex-col gap-1.5">
                                    <Label className="text-xs font-medium text-neutral-700">
                                        {running.length > 0 ? 'Add another report' : 'Which report?'}
                                    </Label>
                                    <select
                                        className="rounded-md border border-neutral-300 bg-white px-2 py-1.5 text-sm shadow-sm"
                                        value={recipe.id}
                                        onChange={(e) => setChosenId(e.target.value)}
                                    >
                                        {available.map((r) => (
                                            <option key={r.id} value={r.id}>
                                                {r.icon} {r.label}
                                            </option>
                                        ))}
                                    </select>
                                    <p className="text-2xs text-neutral-400">{recipe.whatHappens}</p>
                                </div>

                                <ScheduleFields
                                    value={schedule}
                                    onChange={(patch) =>
                                        setOverrides((o) => ({ ...o, [recipe.id]: { ...o[recipe.id], ...patch } }))
                                    }
                                    frequencies={recipe.frequencies ?? ['monthly']}
                                    showDailyCovers={recipe.dailyCoverChoice}
                                    showTimezone
                                    hideCoverText={recipe.id === 'admin_payment_report_due'}
                                />

                                <PaymentReportRecipients
                                    team={team}
                                    loading={teamLoading}
                                    emailIds={emailIds}
                                    whatsappIds={waPicked}
                                    onToggle={toggle}
                                    onToggleAll={toggleAll}
                                />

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
                                    />
                                )}

                                {emailIds.size > 0 && (
                                    <p className="rounded-md bg-neutral-50 p-2 text-2xs text-neutral-500">
                                        Email uses a ready-made template. It is added to your
                                        templates automatically and you can edit it there.
                                    </p>
                                )}

                                <DialogFooter>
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
                                </DialogFooter>
                            </div>
                        )}
                    </div>
                )}
            </DialogContent>
        </Dialog>
    );
}

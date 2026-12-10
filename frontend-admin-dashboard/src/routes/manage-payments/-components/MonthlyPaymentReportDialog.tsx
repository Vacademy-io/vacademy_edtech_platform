/**
 * One-click "monthly payments report" automation, opened from the gear on Manage Payments.
 *
 * The admin ticks who in the team receives it, picks the day / hour / timezone, and presses
 * Create. Behind that it is the ordinary `admin_monthly_payment_export` recipe from Settings →
 * Automations (same workflow, same `[auto:…]` marker), so it also shows up — and can be managed —
 * there. When it already exists the dialog shows it, with Send now / Remove, instead of a second
 * form: the recipe is one-per-institute, and a second copy would mail everyone twice.
 */
import { useMemo, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Checkbox } from '@/components/ui/checkbox';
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
    extractRecipeMarker,
    findRecipeById,
} from '@/routes/settings/-components/Automations/automation-recipes';
import { buildRecipeWorkflow } from '@/routes/settings/-components/Automations/buildRecipeWorkflow';
import { ensureSampleTemplate } from '@/routes/settings/-components/Automations/RecipeConfigureForm';

export const MONTHLY_PAYMENT_RECIPE_ID = 'admin_monthly_payment_export';

/** Roles whose members can be offered as recipients. */
const TEAM_ROLES = ['ADMIN', 'TEACHER', 'COUNSELLOR'];

interface TeamMember {
    id: string;
    name: string;
    email: string | null;
    roles: string[];
}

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
        roles: ((u.roles as Array<{ role_name?: string; status?: string }> | undefined) ?? [])
            .filter((r) => r.status === 'ACTIVE' && r.role_name)
            .map((r) => r.role_name as string),
    }));
}

const COMMON_ZONES = [
    'Asia/Kolkata',
    'Asia/Dubai',
    'Asia/Singapore',
    'Asia/Karachi',
    'Asia/Dhaka',
    'Asia/Kathmandu',
    'Europe/London',
    'Europe/Paris',
    'America/New_York',
    'America/Chicago',
    'America/Los_Angeles',
    'Australia/Sydney',
    'Africa/Nairobi',
    'Africa/Lagos',
];

function timezoneOptions(): string[] {
    let browser = 'Asia/Kolkata';
    try {
        browser = Intl.DateTimeFormat().resolvedOptions().timeZone || browser;
    } catch {
        /* keep the default */
    }
    let all: string[] = [];
    try {
        const fn = (Intl as unknown as { supportedValuesOf?: (key: string) => string[] })
            .supportedValuesOf;
        all = fn ? fn('timeZone') : [];
    } catch {
        all = [];
    }
    return Array.from(new Set([browser, ...COMMON_ZONES, ...all]));
}

function hourLabel(h: number): string {
    const suffix = h < 12 ? 'AM' : 'PM';
    const twelve = h % 12 === 0 ? 12 : h % 12;
    return `${twelve}:00 ${suffix}`;
}

/** "0 0 9 1 * ?" → "day 1 at 9:00 AM"; anything else is shown as stored. */
function describeCron(cron: string | null | undefined): string {
    const parts = (cron ?? '').trim().split(/\s+/);
    if (parts.length >= 5) {
        const hour = Number(parts[2]);
        const day = Number(parts[3]);
        if (Number.isInteger(hour) && Number.isInteger(day) && hour >= 0 && hour < 24) {
            return `day ${day} of every month at ${hourLabel(hour)}`;
        }
    }
    return cron ?? 'a custom schedule';
}

interface Props {
    open: boolean;
    onOpenChange: (open: boolean) => void;
}

export function MonthlyPaymentReportDialog({ open, onOpenChange }: Props) {
    const { t: tSample } = useTranslation('workflowSampleEmailTemplates');
    const queryClient = useQueryClient();
    const instituteId = getInstituteId() ?? '';
    const recipe = useMemo(() => findRecipeById(MONTHLY_PAYMENT_RECIPE_ID)?.recipe, []);

    const { data: workflows = [], isLoading: workflowsLoading } = useQuery({
        ...getActiveWorkflowsQuery(instituteId),
        enabled: open && !!instituteId,
    });
    const existing = useMemo(
        () =>
            workflows.find(
                (wf) => extractRecipeMarker(wf.description) === MONTHLY_PAYMENT_RECIPE_ID
            ),
        [workflows]
    );

    const { data: team = [], isLoading: teamLoading } = useQuery({
        queryKey: ['monthly-payment-report-team', instituteId],
        queryFn: () => fetchTeamMembers(instituteId),
        enabled: open && !!instituteId && !existing,
        staleTime: 5 * 60 * 1000,
    });

    // null = "not touched yet": every ADMIN who has an email is ticked by default.
    const [picked, setPicked] = useState<Set<string> | null>(null);
    const [dayOfMonth, setDayOfMonth] = useState(1);
    const [hour, setHour] = useState(9);
    const zones = useMemo(timezoneOptions, []);
    const [timezone, setTimezone] = useState(zones[0] ?? 'Asia/Kolkata');
    const [busy, setBusy] = useState<'create' | 'send' | 'remove' | null>(null);
    const [confirmRemove, setConfirmRemove] = useState(false);

    const selectable = team.filter((m) => !!m.email);
    const selected = useMemo(
        () =>
            picked ??
            new Set(selectable.filter((m) => m.roles.includes('ADMIN')).map((m) => m.id)),
        [picked, selectable]
    );

    const toggle = (id: string) => {
        const next = new Set(selected);
        if (next.has(id)) next.delete(id);
        else next.add(id);
        setPicked(next);
    };

    const refreshList = () =>
        queryClient.invalidateQueries({
            queryKey: [WORKFLOWS_WITH_SCHEDULES_QUERY_KEY],
            refetchType: 'all',
        });

    const handleCreate = async () => {
        if (!recipe || !instituteId || selected.size === 0) return;
        setBusy('create');
        try {
            const sampleTemplates = buildSampleTemplates(tSample);
            const templateName = await ensureSampleTemplate(
                recipe.defaultSampleTemplateKey ?? recipe.id,
                sampleTemplates
            );
            if (!templateName) {
                toast.error('Could not set up the email template. Please try again.');
                return;
            }
            const chosen = team.filter((m) => selected.has(m.id));
            const dto = buildRecipeWorkflow(
                recipe,
                {
                    templateName,
                    schedule: {
                        frequency: 'monthly',
                        timeOfDay: `${String(hour).padStart(2, '0')}:00`,
                        dayOfMonth,
                        timezone,
                    },
                    recipientUserIds: chosen.map((m) => m.id),
                    recipientRoles: Array.from(new Set(chosen.flatMap((m) => m.roles))).filter(
                        (r) => TEAM_ROLES.includes(r)
                    ),
                },
                instituteId
            );
            await createWorkflow(dto, getUserId());
            await refreshList();
            toast.success('Monthly payments report is on.');
        } catch (err) {
            toast.error(err instanceof Error ? err.message : 'Could not create the automation.');
        } finally {
            setBusy(null);
        }
    };

    const handleSendNow = async () => {
        if (!existing) return;
        setBusy('send');
        try {
            await triggerWorkflowNow(existing.id);
            toast.success('Sent. The team will get last month’s report in a few minutes.');
        } catch (err) {
            toast.error(err instanceof Error ? err.message : 'Could not send the report.');
        } finally {
            setBusy(null);
        }
    };

    const handleRemove = async () => {
        if (!existing) return;
        setBusy('remove');
        try {
            await deleteWorkflow(existing.id);
            await refreshList();
            setConfirmRemove(false);
            setPicked(null);
            toast.success('Monthly payments report removed.');
        } catch (err) {
            toast.error(err instanceof Error ? err.message : 'Could not remove the automation.');
        } finally {
            setBusy(null);
        }
    };

    const schedule = existing?.schedules?.[0];

    return (
        <Dialog open={open} onOpenChange={onOpenChange}>
            <DialogContent className="max-h-screen max-w-lg overflow-y-auto">
                <DialogHeader>
                    <DialogTitle>Monthly payments report</DialogTitle>
                    <DialogDescription>
                        Every month your team gets last month’s paid, pending and failed numbers,
                        with download links for the same Invoices ZIP and payments CSV as the
                        Export button.
                    </DialogDescription>
                </DialogHeader>

                {workflowsLoading ? (
                    <p className="py-6 text-center text-caption text-neutral-500">Loading…</p>
                ) : existing ? (
                    <div className="flex flex-col gap-3">
                        <div className="rounded-lg border border-success-200 bg-success-50 p-3">
                            <p className="text-subtitle font-semibold text-success-700">
                                This report is on
                            </p>
                            <p className="mt-1 text-caption text-success-700">
                                Sent on{' '}
                                {schedule ? describeCron(schedule.cron_expression) : 'its schedule'}
                                {schedule?.timezone ? ` (${schedule.timezone})` : ''}.
                            </p>
                            {schedule?.next_run_at && (
                                <p className="mt-0.5 text-2xs text-success-700">
                                    Next send: {new Date(schedule.next_run_at).toLocaleString()}
                                </p>
                            )}
                        </div>
                        <p className="text-caption text-neutral-500">
                            To change who receives it or when, remove it and set it up again. It is
                            also listed under Settings → Automations → Payment Reports.
                        </p>
                        {confirmRemove ? (
                            <div className="rounded-lg border border-danger-200 bg-danger-50 p-3">
                                <p className="text-caption text-danger-600">
                                    Remove this automation? The team stops getting the monthly
                                    report.
                                </p>
                                <div className="mt-2 flex gap-2">
                                    <MyButton
                                        buttonType="secondary"
                                        scale="medium"
                                        onClick={() => setConfirmRemove(false)}
                                        disable={busy !== null}
                                    >
                                        Keep it
                                    </MyButton>
                                    <MyButton
                                        buttonType="primary"
                                        scale="medium"
                                        onClick={() => void handleRemove()}
                                        disable={busy !== null}
                                    >
                                        {busy === 'remove' ? 'Removing…' : 'Yes, remove'}
                                    </MyButton>
                                </div>
                            </div>
                        ) : (
                            <DialogFooter className="gap-2 sm:justify-between">
                                <MyButton
                                    buttonType="secondary"
                                    scale="medium"
                                    onClick={() => setConfirmRemove(true)}
                                    disable={busy !== null}
                                >
                                    Remove
                                </MyButton>
                                <MyButton
                                    buttonType="primary"
                                    scale="medium"
                                    onClick={() => void handleSendNow()}
                                    disable={busy !== null}
                                >
                                    {busy === 'send' ? 'Sending…' : 'Send last month’s report now'}
                                </MyButton>
                            </DialogFooter>
                        )}
                    </div>
                ) : (
                    <div className="flex flex-col gap-4">
                        <div className="flex flex-col gap-1.5">
                            <Label className="text-xs font-medium text-neutral-700">
                                Who should get it?
                            </Label>
                            <div className="max-h-52 overflow-y-auto rounded-lg border border-neutral-200 p-1">
                                {teamLoading ? (
                                    <p className="p-3 text-caption text-neutral-500">
                                        Loading team…
                                    </p>
                                ) : team.length === 0 ? (
                                    <p className="p-3 text-caption text-neutral-500">
                                        No team members found.
                                    </p>
                                ) : (
                                    team.map((m) => {
                                        const hasEmail = !!m.email;
                                        return (
                                            <label
                                                key={m.id}
                                                className={`flex items-start gap-2 rounded-md p-2 ${
                                                    hasEmail
                                                        ? 'cursor-pointer hover:bg-neutral-50'
                                                        : 'opacity-50'
                                                }`}
                                            >
                                                <Checkbox
                                                    className="mt-0.5"
                                                    disabled={!hasEmail}
                                                    checked={hasEmail && selected.has(m.id)}
                                                    onCheckedChange={() => toggle(m.id)}
                                                />
                                                <span className="flex flex-col">
                                                    <span className="text-caption text-neutral-800">
                                                        {m.name}
                                                        {m.roles.length > 0 && (
                                                            <span className="ml-1.5 text-2xs text-neutral-400">
                                                                {m.roles.join(', ')}
                                                            </span>
                                                        )}
                                                    </span>
                                                    <span className="text-2xs text-neutral-500">
                                                        {m.email ?? 'No email on file'}
                                                    </span>
                                                </span>
                                            </label>
                                        );
                                    })
                                )}
                            </div>
                            <p className="text-2xs text-neutral-400">
                                {selected.size} selected. Admins are ticked by default.
                            </p>
                        </div>

                        <div className="flex flex-col gap-1.5">
                            <Label className="text-xs font-medium text-neutral-700">
                                When should it go out?
                            </Label>
                            <div className="flex flex-wrap items-center gap-2 text-sm">
                                <span className="text-neutral-600">Every month on day</span>
                                <select
                                    className="rounded-md border border-neutral-300 bg-white px-2 py-1.5 text-sm shadow-sm"
                                    value={dayOfMonth}
                                    onChange={(e) => setDayOfMonth(Number(e.target.value))}
                                >
                                    {Array.from({ length: 28 }, (_, i) => i + 1).map((d) => (
                                        <option key={d} value={d}>
                                            {d}
                                        </option>
                                    ))}
                                </select>
                                <span className="text-neutral-600">at</span>
                                <select
                                    className="rounded-md border border-neutral-300 bg-white px-2 py-1.5 text-sm shadow-sm"
                                    value={hour}
                                    onChange={(e) => setHour(Number(e.target.value))}
                                >
                                    {Array.from({ length: 24 }, (_, i) => i).map((h) => (
                                        <option key={h} value={h}>
                                            {hourLabel(h)}
                                        </option>
                                    ))}
                                </select>
                            </div>
                            <div className="flex flex-wrap items-center gap-2 text-sm">
                                <span className="text-neutral-600">Timezone</span>
                                <select
                                    className="max-w-xs rounded-md border border-neutral-300 bg-white px-2 py-1.5 text-sm shadow-sm"
                                    value={timezone}
                                    onChange={(e) => setTimezone(e.target.value)}
                                >
                                    {zones.map((z) => (
                                        <option key={z} value={z}>
                                            {z}
                                        </option>
                                    ))}
                                </select>
                            </div>
                            <p className="text-2xs text-neutral-400">
                                The report always covers the previous calendar month. Day 1–28 so
                                every month has it.
                            </p>
                        </div>

                        <p className="rounded-md bg-neutral-50 p-2 text-2xs text-neutral-500">
                            Uses a ready-made “Monthly Payments Report” email template. It is added
                            to your templates automatically and you can edit it there.
                        </p>

                        <DialogFooter>
                            <MyButton
                                buttonType="secondary"
                                scale="medium"
                                onClick={() => onOpenChange(false)}
                                disable={busy !== null}
                            >
                                Cancel
                            </MyButton>
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                onClick={() => void handleCreate()}
                                disable={busy !== null || selected.size === 0 || !recipe}
                            >
                                {busy === 'create' ? 'Creating…' : 'Create automation'}
                            </MyButton>
                        </DialogFooter>
                    </div>
                )}
            </DialogContent>
        </Dialog>
    );
}

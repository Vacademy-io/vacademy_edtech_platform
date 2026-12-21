/**
 * Settings → Payment reminders: the institute's reminder schedule for memberships
 * (FEE_REMINDER_SETTING, read by FeeReminderService) and calendar-month billing
 * (PAYMENT_SETTING.calendarMonthBilling). Both off by default.
 *
 * Reminders are sent by the institute's own workflow: each step fires the event
 * "Membership Payment Reminder" (and once, "Membership Payment Red List"). The event carries
 * the finished words (the institute's wording below, or the default), so the Automations recipe
 * "Send fee reminders by email and WhatsApp" only passes them on.
 *
 * Optional, all off unless saved: invoices raised ahead of the due date (invoice_days_before),
 * a pause for everyone (paused_until), the learner dashboard pop-up (student_popup) and the
 * institute's own wording per message (messages; only wording that differs from the default).
 */
import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { useNavigate } from '@tanstack/react-router';
import { ArrowRight, Bell, CalendarBlank, Lightning, Receipt } from '@phosphor-icons/react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Switch } from '@/components/ui/switch';
import { Label } from '@/components/ui/label';
import { Skeleton } from '@/components/ui/skeleton';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { FEE_REMINDER_MESSAGES, GET_INSITITUTE_SETTINGS } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { SettingsTabs } from '../-constants/terms';
import {
    FEE_MESSAGE_KEYS,
    messagesToSave,
    sameWording,
    type FeeMessageKey,
    type FeeReminderMessagesResponse,
} from './payment-reminders/fee-reminder-wording';
import { FeeReminderWhatsAppTemplates, FeeReminderWording } from './payment-reminders/FeeReminderWording';

const REMINDER_KEY = 'FEE_REMINDER_SETTING';
const PAYMENT_KEY = 'PAYMENT_SETTING';
const SAVE_URL = GET_INSITITUTE_SETTINGS.replace('/get', '/save-setting');
const QUERY_KEY = 'payment-reminder-settings';
const MESSAGES_QUERY_KEY = 'payment-reminder-messages';
/** Days before the due date each month's invoice is raised, when that is first switched on. */
const DEFAULT_INVOICE_DAYS = 7;

interface ReminderSettings {
    enabled: boolean;
    days_before: number[];
    on_due_date: boolean;
    overdue_every_days: number;
    stop_after_days: number | null;
    red_list_after_days: number | null;
    include_autopay: boolean;
    send_hour: number;
    /** Raise each month's invoice (a proforma) this many days before the due date; null = off. */
    invoice_days_before: number | null;
    /** yyyy-MM-dd: no reminder to anyone before this day; null = not paused. */
    paused_until: string | null;
    /** The learner dashboard pops up fees due today or overdue. */
    student_popup: boolean;
    /** The institute's own wording, keyed BEFORE_SINGLE … POPUP_OVERDUE. */
    messages: Record<string, string>;
}

const DEFAULTS: ReminderSettings = {
    enabled: false,
    days_before: [7],
    on_due_date: true,
    overdue_every_days: 2,
    stop_after_days: null,
    red_list_after_days: 15,
    include_autopay: false,
    send_hour: 9,
    invoice_days_before: null,
    paused_until: null,
    student_popup: false,
    messages: {},
};

interface Loaded {
    reminders: ReminderSettings;
    /** The whole PAYMENT_SETTING data, kept so saving one flag never drops the others. */
    payment: Record<string, unknown>;
}

const getSetting = async (settingKey: string) => {
    const res = await authenticatedAxiosInstance.get(GET_INSITITUTE_SETTINGS, {
        params: { instituteId: getCurrentInstituteId(), settingKey },
    });
    return (res.data?.data ?? null) as Record<string, unknown> | null;
};

const saveSetting = (settingKey: string, name: string, data: unknown) =>
    authenticatedAxiosInstance.post(
        SAVE_URL,
        { setting_name: name, setting_data: data },
        { params: { instituteId: getCurrentInstituteId(), settingKey } }
    );

const load = async (): Promise<Loaded> => {
    const [r, p] = await Promise.all([getSetting(REMINDER_KEY), getSetting(PAYMENT_KEY)]);
    return { reminders: { ...DEFAULTS, ...(r ?? {}) } as ReminderSettings, payment: p ?? {} };
};

const loadMessages = async (): Promise<FeeReminderMessagesResponse> => {
    const res = await authenticatedAxiosInstance.get(FEE_REMINDER_MESSAGES, {
        params: { instituteId: getCurrentInstituteId() },
    });
    const d = (res.data ?? {}) as Partial<FeeReminderMessagesResponse>;
    return {
        defaults: d.defaults ?? {},
        current: d.current ?? {},
        whatsapp: d.whatsapp ?? [],
        placeholders: d.placeholders ?? [],
    };
};

/** Today in the browser's time zone, yyyy-MM-dd (the date input's format). */
const todayIso = () => {
    const d = new Date();
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
};

const parseDays = (text: string): number[] =>
    Array.from(
        new Set(
            text
                .split(/[,\s]+/)
                .map((x) => Number(x))
                .filter((n) => Number.isInteger(n) && n > 0 && n <= 60)
        )
    ).sort((a, b) => b - a);

const NumberField = ({
    id,
    label,
    hint,
    value,
    onChange,
    disabled,
}: {
    id: string;
    label: string;
    hint?: string;
    value: string;
    onChange: (v: string) => void;
    disabled?: boolean;
}) => (
    <div className="space-y-1">
        <Label htmlFor={id}>{label}</Label>
        <MyInput
            id={id}
            inputType="text"
            input={value}
            onChangeFunction={(e) => onChange(e.target.value)}
            disabled={disabled}
            className="w-full sm:w-40"
        />
        {hint && <p className="text-caption text-neutral-500">{hint}</p>}
    </div>
);

export default function PaymentReminderSettings() {
    const { t } = useTranslation('settingsPaymentReminders');
    const queryClient = useQueryClient();
    const navigate = useNavigate();
    const { data, isLoading, isError, refetch } = useQuery({ queryKey: [QUERY_KEY], queryFn: load });
    const messagesQuery = useQuery({ queryKey: [MESSAGES_QUERY_KEY], queryFn: loadMessages });

    const [r, setR] = useState<ReminderSettings>(DEFAULTS);
    const [daysText, setDaysText] = useState('7');
    const [calendar, setCalendar] = useState(false);
    const [invoiceDaysText, setInvoiceDaysText] = useState(String(DEFAULT_INVOICE_DAYS));
    /** On-screen wording; a key is missing until the wording has loaded (then it is left as saved). */
    const [wording, setWording] = useState<Partial<Record<FeeMessageKey, string>>>({});
    const [dirty, setDirty] = useState(false);

    useEffect(() => {
        if (!data) return;
        setR(data.reminders);
        setDaysText(data.reminders.days_before.join(', '));
        setCalendar(Boolean(data.payment.calendarMonthBilling));
        setInvoiceDaysText(
            data.reminders.invoice_days_before == null
                ? String(DEFAULT_INVOICE_DAYS)
                : String(data.reminders.invoice_days_before)
        );
        setDirty(false);
    }, [data]);

    useEffect(() => {
        const m = messagesQuery.data;
        if (!m) return;
        const next: Partial<Record<FeeMessageKey, string>> = {};
        for (const key of FEE_MESSAGE_KEYS) next[key] = m.current[key] ?? m.defaults[key] ?? '';
        setWording(next);
    }, [messagesQuery.data]);

    const changeWording = (key: FeeMessageKey, text: string) => {
        setWording((prev) => ({ ...prev, [key]: text }));
        setDirty(true);
    };
    /** The wording on screen is not what the saved WhatsApp templates were built from. */
    const wordingUnsaved = (() => {
        const m = messagesQuery.data;
        if (!m) return false;
        return FEE_MESSAGE_KEYS.some((k) => {
            const text = wording[k];
            if (text === undefined) return false;
            // An emptied message goes back to the default when saved.
            return !sameWording(text.trim() ? text : m.defaults[k], m.current[k]);
        });
    })();

    const patch = (p: Partial<ReminderSettings>) => {
        setR((prev) => ({ ...prev, ...p }));
        setDirty(true);
    };

    const { mutateAsync } = useMutation({
        mutationFn: async () => {
            const invoiceDays = Number(invoiceDaysText);
            const reminders: ReminderSettings = {
                ...r,
                days_before: parseDays(daysText),
                invoice_days_before:
                    r.invoice_days_before == null
                        ? null
                        : Number.isInteger(invoiceDays) && invoiceDays >= 0 && invoiceDays <= 60
                          ? invoiceDays
                          : DEFAULT_INVOICE_DAYS,
                paused_until: r.paused_until || null,
                messages: messagesToSave(wording, messagesQuery.data?.defaults ?? {}, r.messages),
            };
            await saveSetting(REMINDER_KEY, 'Payment reminders', reminders);
            if (Boolean(data?.payment.calendarMonthBilling) !== calendar) {
                // Read the latest copy again just before writing, so a change saved elsewhere is kept.
                const latest = (await getSetting(PAYMENT_KEY)) ?? {};
                await saveSetting(PAYMENT_KEY, 'Payment Settings', { ...latest, calendarMonthBilling: calendar });
            }
        },
        onSuccess: () => {
            toast.success(t('saved'));
            queryClient.invalidateQueries({ queryKey: [QUERY_KEY] });
            // The WhatsApp templates follow the saved wording.
            queryClient.invalidateQueries({ queryKey: [MESSAGES_QUERY_KEY] });
        },
        onError: () => toast.error(t('saveFailed')),
    });

    const num = (v: string): number | null => {
        const n = Number(v);
        return v.trim() === '' || !Number.isFinite(n) || n <= 0 ? null : Math.round(n);
    };

    const days = parseDays(daysText);
    const summary = [
        ...days.map((d) => t('summary.before', { count: d })),
        ...(r.on_due_date ? [t('summary.due')] : []),
        ...(r.overdue_every_days > 0
            ? [
                  r.stop_after_days
                      ? t('summary.afterUntil', { every: r.overdue_every_days, until: r.stop_after_days })
                      : t('summary.after', { every: r.overdue_every_days }),
              ]
            : []),
    ];

    if (isLoading) {
        return (
            <div className="space-y-4 p-6">
                <Skeleton className="h-40 w-full" />
                <Skeleton className="h-28 w-full" />
            </div>
        );
    }
    if (isError) {
        return (
            <div className="flex items-center gap-3 p-6 text-body text-danger-600">
                {t('loadFailed')}
                <MyButton type="button" buttonType="text" scale="small" onClick={() => refetch()}>
                    {t('retry')}
                </MyButton>
            </div>
        );
    }

    return (
        <div className="space-y-6 p-6">
            <Card>
                <CardHeader>
                    <CardTitle className="flex items-center gap-2">
                        <Bell className="size-5 text-primary-500" />
                        {t('reminders.title')}
                    </CardTitle>
                    <CardDescription>{t('reminders.description')}</CardDescription>
                </CardHeader>
                <CardContent className="space-y-6">
                    <div className="flex items-center gap-3">
                        <Switch
                            id="fee-reminders-enabled"
                            checked={r.enabled}
                            onCheckedChange={(v) => patch({ enabled: v })}
                        />
                        <Label htmlFor="fee-reminders-enabled" className="cursor-pointer">
                            {t('reminders.toggle')}
                        </Label>
                    </div>

                    <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                        <NumberField
                            id="fee-days-before"
                            label={t('reminders.daysBefore')}
                            hint={t('reminders.daysBeforeHint')}
                            value={daysText}
                            onChange={(v) => {
                                setDaysText(v);
                                setDirty(true);
                            }}
                            disabled={!r.enabled}
                        />
                        <div className="flex items-center gap-3 self-end pb-6">
                            <Switch
                                id="fee-on-due"
                                checked={r.on_due_date}
                                disabled={!r.enabled}
                                onCheckedChange={(v) => patch({ on_due_date: v })}
                            />
                            <Label htmlFor="fee-on-due">{t('reminders.onDueDate')}</Label>
                        </div>
                        <NumberField
                            id="fee-every"
                            label={t('reminders.every')}
                            hint={t('reminders.everyHint')}
                            value={r.overdue_every_days ? String(r.overdue_every_days) : ''}
                            onChange={(v) => patch({ overdue_every_days: num(v) ?? 0 })}
                            disabled={!r.enabled}
                        />
                        <NumberField
                            id="fee-stop"
                            label={t('reminders.stopAfter')}
                            hint={t('reminders.stopAfterHint')}
                            value={r.stop_after_days ? String(r.stop_after_days) : ''}
                            onChange={(v) => patch({ stop_after_days: num(v) })}
                            disabled={!r.enabled}
                        />
                        <NumberField
                            id="fee-red-list"
                            label={t('reminders.redList')}
                            hint={t('reminders.redListHint')}
                            value={r.red_list_after_days ? String(r.red_list_after_days) : ''}
                            onChange={(v) => patch({ red_list_after_days: num(v) })}
                            disabled={!r.enabled}
                        />
                        <NumberField
                            id="fee-hour"
                            label={t('reminders.sendHour')}
                            hint={t('reminders.sendHourHint')}
                            value={String(r.send_hour)}
                            onChange={(v) => {
                                const n = Number(v);
                                if (v.trim() === '' || (Number.isInteger(n) && n >= 0 && n <= 23)) {
                                    patch({ send_hour: v.trim() === '' ? 9 : n });
                                }
                            }}
                            disabled={!r.enabled}
                        />
                    </div>

                    <div className="flex items-center gap-3">
                        <Switch
                            id="fee-autopay"
                            checked={r.include_autopay}
                            disabled={!r.enabled}
                            onCheckedChange={(v) => patch({ include_autopay: v })}
                        />
                        <Label htmlFor="fee-autopay">{t('reminders.includeAutopay')}</Label>
                    </div>

                    {r.enabled && (
                        <div className="rounded-lg border border-neutral-200 bg-neutral-50 p-4 text-body text-neutral-700">
                            <p className="mb-1 font-semibold">{t('summary.title')}</p>
                            <p>{summary.length ? summary.join(' · ') : t('summary.none')}</p>
                            {r.red_list_after_days && (
                                <p className="mt-1 text-caption text-neutral-500">
                                    {t('summary.redList', { count: r.red_list_after_days })}
                                </p>
                            )}
                        </div>
                    )}

                    <div className="flex items-start gap-2 rounded-md bg-info-50 p-3 text-caption text-info-700 ring-1 ring-info-200">
                        <Lightning className="mt-0.5 size-4 shrink-0" />
                        <span>{t('reminders.workflowNote')}</span>
                    </div>
                </CardContent>
            </Card>

            <Card>
                <CardHeader>
                    <CardTitle className="flex items-center gap-2">
                        <Receipt className="size-5 text-primary-500" />
                        {t('more.title')}
                    </CardTitle>
                    <CardDescription>{t('more.description')}</CardDescription>
                </CardHeader>
                <CardContent className="space-y-6">
                    <div className="space-y-3">
                        <div className="flex items-center gap-3">
                            <Switch
                                id="fee-invoices-ahead"
                                checked={r.invoice_days_before != null}
                                onCheckedChange={(v) => {
                                    const n = Number(invoiceDaysText);
                                    patch({
                                        invoice_days_before: v
                                            ? Number.isInteger(n) && n >= 0 && n <= 60
                                                ? n
                                                : DEFAULT_INVOICE_DAYS
                                            : null,
                                    });
                                    if (v && !(Number.isInteger(n) && n >= 0 && n <= 60)) {
                                        setInvoiceDaysText(String(DEFAULT_INVOICE_DAYS));
                                    }
                                }}
                            />
                            <Label htmlFor="fee-invoices-ahead" className="cursor-pointer">
                                {t('invoices.toggle')}
                            </Label>
                        </div>
                        {r.invoice_days_before != null && (
                            <NumberField
                                id="fee-invoice-days"
                                label={t('invoices.daysBefore')}
                                hint={t('invoices.daysBeforeHint')}
                                value={invoiceDaysText}
                                onChange={(v) => {
                                    setInvoiceDaysText(v);
                                    const n = Number(v);
                                    if (v.trim() !== '' && Number.isInteger(n) && n >= 0 && n <= 60) {
                                        patch({ invoice_days_before: n });
                                    } else {
                                        setDirty(true);
                                    }
                                }}
                            />
                        )}
                        <ul className="list-disc space-y-1 pl-5 text-caption text-neutral-500">
                            <li>{t('invoices.hintProforma')}</li>
                            <li>{t('invoices.hintPerMonth')}</li>
                            <li>{t('invoices.hintOneMessage')}</li>
                        </ul>
                    </div>

                    <div className="space-y-2">
                        <Label htmlFor="fee-paused-until">{t('pause.label')}</Label>
                        <div className="flex flex-wrap items-center gap-2">
                            <MyInput
                                id="fee-paused-until"
                                inputType="date"
                                input={r.paused_until ?? ''}
                                onChangeFunction={(e) => patch({ paused_until: e.target.value || null })}
                                className="w-full sm:w-48"
                            />
                            <MyButton
                                type="button"
                                buttonType="text"
                                scale="small"
                                disable={!r.paused_until}
                                onClick={() => patch({ paused_until: null })}
                            >
                                {t('pause.clear')}
                            </MyButton>
                        </div>
                        <p className="text-caption text-neutral-500">{t('pause.hint')}</p>
                        {r.paused_until && r.paused_until > todayIso() && (
                            <p className="text-caption font-semibold text-warning-700">
                                {t('pause.active', { date: r.paused_until })}
                            </p>
                        )}
                    </div>

                    <div className="flex items-center gap-3">
                        <Switch
                            id="fee-student-popup"
                            checked={r.student_popup}
                            onCheckedChange={(v) => patch({ student_popup: v })}
                        />
                        <Label htmlFor="fee-student-popup" className="cursor-pointer">
                            {t('popup.toggle')}
                        </Label>
                    </div>
                </CardContent>
            </Card>

            <FeeReminderWording
                data={messagesQuery.data}
                wording={wording}
                onChange={changeWording}
                isLoading={messagesQuery.isLoading}
                isError={messagesQuery.isError}
                onRetry={() => messagesQuery.refetch()}
            />

            <FeeReminderWhatsAppTemplates
                data={messagesQuery.data}
                unsaved={wordingUnsaved}
                isLoading={messagesQuery.isLoading}
                isError={messagesQuery.isError}
                onRetry={() => messagesQuery.refetch()}
            />

            <div className="flex flex-col gap-3 rounded-lg border border-primary-200 bg-primary-50 p-4 sm:flex-row sm:items-center sm:justify-between">
                <div className="flex items-start gap-2 text-body text-neutral-700">
                    <Lightning className="mt-0.5 size-5 shrink-0 text-primary-500" />
                    <span>{t('automation.note')}</span>
                </div>
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="medium"
                    className="shrink-0"
                    onClick={() =>
                        navigate({ to: '/settings', search: { selectedTab: SettingsTabs.Automations } })
                    }
                >
                    {t('automation.open')}
                    <ArrowRight className="size-4" />
                </MyButton>
            </div>

            <Card>
                <CardHeader>
                    <CardTitle className="flex items-center gap-2">
                        <CalendarBlank className="size-5 text-primary-500" />
                        {t('calendar.title')}
                    </CardTitle>
                    <CardDescription>{t('calendar.description')}</CardDescription>
                </CardHeader>
                <CardContent>
                    <div className="flex items-center gap-3">
                        <Switch
                            id="calendar-billing"
                            checked={calendar}
                            onCheckedChange={(v) => {
                                setCalendar(v);
                                setDirty(true);
                            }}
                        />
                        <Label htmlFor="calendar-billing" className="cursor-pointer">
                            {t('calendar.toggle')}
                        </Label>
                    </div>
                </CardContent>
            </Card>

            <div className="flex justify-end">
                <MyButton
                    type="button"
                    buttonType="primary"
                    scale="medium"
                    disable={!dirty}
                    onAsyncClick={() => mutateAsync()}
                    loadingText={t('saving')}
                >
                    {t('save')}
                </MyButton>
            </div>
        </div>
    );
}

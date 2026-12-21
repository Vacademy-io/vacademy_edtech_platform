/**
 * Settings → Absence follow-up (ABSENCE_FOLLOWUP_SETTING, read by AbsenceFollowupService). Off by
 * default. Learners who miss live classes in a row without telling the institute move through
 * stages UL1, UL2 … (F1, F2 … when they never attended since their first class). A Reminder hold
 * or Pause in Breaks and holds covering the class date is informed leave and does not count.
 *
 * Saved the same way as Payment reminders: the whole `data` object, so hidden keys
 * (pilot_user_ids) are kept.
 */
import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { useNavigate } from '@tanstack/react-router';
import {
    ArrowRight,
    Bell,
    CalendarBlank,
    CheckCircle,
    Info,
    Lightning,
    ListChecks,
    UsersThree,
    WarningCircle,
} from '@phosphor-icons/react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Switch } from '@/components/ui/switch';
import { Label } from '@/components/ui/label';
import { Checkbox } from '@/components/ui/checkbox';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Skeleton } from '@/components/ui/skeleton';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { MultiSelect } from '@/components/design-system/multi-select';
import { AbsenceStageBadge } from '@/components/shared/absence-stage-badge';
import { cn } from '@/lib/utils';
import { formatDate } from '@/lib/formatters';
import { todayInZone } from '@/routes/engagement/-utils/format';
import { useJourneyStatusSettings } from '@/services/journey-status';
import {
    ABSENCE_DEFAULTS,
    ABSENCE_MESSAGE_KEYS,
    absenceKeys,
    fetchAbsenceMessages,
    fetchAbsenceSettings,
    saveAbsenceSettings,
    type AbsenceMessageKey,
    type AbsenceSettings,
} from '@/services/absence-followup';
import { SettingsTabs } from '../-constants/terms';
import { sameWording } from './payment-reminders/fee-reminder-wording';
import { AbsenceWhatsAppTemplates, AbsenceWording } from './absence-followup/AbsenceWording';
import { AbsencePreview } from './absence-followup/AbsencePreview';
import { clampInt, settingsToSave, toggleStage } from './absence-followup/absence-settings-utils';
import { useAbsenceStaffOptions } from './absence-followup/staff-options';

/** yyyy-MM-dd → a local date for display (no UTC shift). */
const dayLabel = (day: string) => {
    const [y, m, d] = day.split('-').map(Number);
    return y && m && d ? formatDate(new Date(y, m - 1, d)) : day;
};

/** yyyy-MM-dd, `days` before `day`. */
const daysBefore = (day: string, days: number) => {
    const [y, m, d] = day.split('-').map(Number);
    const date = new Date(y ?? 1970, (m ?? 1) - 1, (d ?? 1) - days);
    return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
};

type StageList = 'student_message_stages' | 'student_reminder_stages' | 'staff_alert_stages';
const STAGE_ROWS: StageList[] = [
    'student_message_stages',
    'student_reminder_stages',
    'staff_alert_stages',
];

export default function AbsenceFollowupSettings() {
    const { t } = useTranslation('settingsAbsenceFollowup');
    const queryClient = useQueryClient();
    const navigate = useNavigate();
    const today = todayInZone();
    const { data, isLoading, isError, refetch } = useQuery({
        queryKey: absenceKeys.settings,
        queryFn: fetchAbsenceSettings,
    });
    const messagesQuery = useQuery({
        queryKey: absenceKeys.messages,
        queryFn: fetchAbsenceMessages,
    });
    const journey = useJourneyStatusSettings();
    const staffOptions = useAbsenceStaffOptions();

    const [s, setS] = useState<AbsenceSettings>(ABSENCE_DEFAULTS);
    const [wording, setWording] = useState<Partial<Record<AbsenceMessageKey, string>>>({});
    const [dirty, setDirty] = useState(false);
    const [editingFrom, setEditingFrom] = useState(false);
    const [maxText, setMaxText] = useState('4');
    const [minutesText, setMinutesText] = useState('30');
    const [riskText, setRiskText] = useState('14');

    useEffect(() => {
        if (!data) return;
        setS(data);
        setMaxText(String(data.max_stage));
        setMinutesText(String(data.minutes_before));
        setRiskText(String(data.risk_after_days));
        setDirty(false);
    }, [data]);

    useEffect(() => {
        const m = messagesQuery.data;
        if (!m) return;
        const next: Partial<Record<AbsenceMessageKey, string>> = {};
        for (const key of ABSENCE_MESSAGE_KEYS) next[key] = m.current[key] ?? m.defaults[key] ?? '';
        setWording(next);
    }, [messagesQuery.data]);

    const patch = (p: Partial<AbsenceSettings>) => {
        setS((prev) => ({ ...prev, ...p }));
        setDirty(true);
    };

    const wordingUnsaved = (() => {
        const m = messagesQuery.data;
        if (!m) return false;
        return ABSENCE_MESSAGE_KEYS.some((k) => {
            const text = wording[k];
            if (text === undefined) return false;
            return !sameWording(
                text.trim() ? text : m.defaults[k],
                m.current[k] ?? m.defaults[k]
            );
        });
    })();

    const { mutateAsync } = useMutation({
        mutationFn: async () => {
            const next = settingsToSave(
                {
                    ...s,
                    max_stage: clampInt(maxText, 1, 10, s.max_stage),
                    minutes_before: clampInt(minutesText, 5, 240, s.minutes_before),
                    risk_after_days: clampInt(riskText, 0, 120, s.risk_after_days),
                },
                wording,
                messagesQuery.data?.defaults ?? {},
                today
            );
            await saveAbsenceSettings(next);
        },
        onSuccess: () => {
            toast.success(t('saved'));
            setEditingFrom(false);
            queryClient.invalidateQueries({ queryKey: absenceKeys.settings });
            queryClient.invalidateQueries({ queryKey: absenceKeys.messages });
            queryClient.invalidateQueries({ queryKey: ['absence-followup-list'] });
        },
        onError: () => toast.error(t('saveFailed')),
    });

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

    const maxStage = clampInt(maxText, 1, 10, s.max_stage);
    const stageNumbers = Array.from({ length: maxStage }, (_, i) => i + 1);
    const countFrom = s.count_from || (s.enabled ? today : null);
    const roleOptions = staffOptions.roleOptions.map((r) => ({ label: r.label, value: r.name }));
    const staffList = staffOptions.staff.map((m) => ({
        label: m.email ? `${m.name} (${m.email})` : m.name,
        value: m.id,
    }));
    // Picked people who are not in the list (left, or the list failed): keep them selectable.
    for (const id of s.staff.user_ids) {
        if (!staffList.some((o) => o.value === id)) staffList.push({ label: t('staff.notInTeam'), value: id });
    }
    const noStaff =
        !s.staff.batch_teachers && s.staff.user_ids.length === 0 && s.staff.roles.length === 0;
    const noChannel = !s.channels.bell && !s.channels.push && !s.channels.email;
    const goTo = (tab: SettingsTabs) => navigate({ to: '/settings', search: { selectedTab: tab } });

    return (
        <div className="space-y-6 p-6">
            {/* ── Switch + how it works ─────────────────────────────────── */}
            <Card>
                <CardHeader>
                    <CardTitle className="flex items-center gap-2">
                        <Bell className="size-5 text-primary-500" />
                        {t('main.title')}
                    </CardTitle>
                    <CardDescription>{t('main.description')}</CardDescription>
                </CardHeader>
                <CardContent className="space-y-5">
                    <div className="flex items-center gap-3">
                        <Switch
                            id="absence-enabled"
                            checked={s.enabled}
                            onCheckedChange={(v) =>
                                patch(
                                    v && !s.count_from
                                        ? { enabled: v, count_from: today }
                                        : { enabled: v }
                                )
                            }
                        />
                        <Label htmlFor="absence-enabled" className="cursor-pointer">
                            {t('main.toggle')}
                        </Label>
                    </div>

                    <div className="space-y-2">
                        <div className="flex flex-wrap items-center gap-2 text-body text-neutral-700">
                            <CalendarBlank className="size-4 text-neutral-500" />
                            {countFrom ? (
                                <span>{t('main.countingFrom', { date: dayLabel(countFrom) })}</span>
                            ) : (
                                <span className="text-neutral-500">
                                    {t('main.countingFromUnset')}
                                </span>
                            )}
                            {!editingFrom && (
                                <MyButton
                                    type="button"
                                    buttonType="text"
                                    scale="small"
                                    onClick={() => setEditingFrom(true)}
                                >
                                    {t('main.change')}
                                </MyButton>
                            )}
                        </div>
                        {editingFrom && (
                            <MyInput
                                id="absence-count-from"
                                inputType="date"
                                input={s.count_from ?? ''}
                                onChangeFunction={(e) =>
                                    patch({ count_from: e.target.value || null })
                                }
                                className="w-full sm:w-48"
                            />
                        )}
                        <p className="text-caption text-neutral-500">
                            {t('main.countingFromHint')}
                        </p>
                    </div>

                    <div className="space-y-2 rounded-lg border border-neutral-200 bg-neutral-50 p-4 text-body text-neutral-700">
                        <p className="flex items-center gap-2 font-semibold">
                            <Info className="size-4 text-primary-500" />
                            {t('how.title')}
                        </p>
                        <ul className="list-disc space-y-1 ps-5">
                            <li>
                                <span className="inline-flex flex-wrap items-center gap-1">
                                    <AbsenceStageBadge stage="UL1" />
                                    <AbsenceStageBadge stage="UL2" />
                                    <AbsenceStageBadge stage="UL4" />
                                </span>{' '}
                                {t('how.ul')}
                            </li>
                            <li>
                                <AbsenceStageBadge stage="F1" /> {t('how.first')}
                            </li>
                            <li>
                                {t('how.informed')}{' '}
                                <button
                                    type="button"
                                    className="font-semibold text-primary-500 hover:underline"
                                    onClick={() => goTo(SettingsTabs.EnrolmentBreaks)}
                                >
                                    {t('how.breaksLink')}
                                </button>
                            </li>
                            <li>{t('how.student')}</li>
                            <li>{t('how.staff')}</li>
                            <li>{t('how.risk')}</li>
                            <li>{t('how.automation')}</li>
                        </ul>
                    </div>
                </CardContent>
            </Card>

            {/* ── Stages ─────────────────────────────────────────────────── */}
            <Card>
                <CardHeader>
                    <CardTitle className="flex items-center gap-2">
                        <ListChecks className="size-5 text-primary-500" />
                        {t('stages.title')}
                    </CardTitle>
                    <CardDescription>{t('stages.description')}</CardDescription>
                </CardHeader>
                <CardContent className="space-y-5">
                    <div className="space-y-1">
                        <Label htmlFor="absence-max-stage">{t('stages.max')}</Label>
                        <MyInput
                            id="absence-max-stage"
                            inputType="number"
                            input={maxText}
                            onChangeFunction={(e) => {
                                setMaxText(e.target.value);
                                setDirty(true);
                            }}
                            className="w-full sm:w-32"
                        />
                        <p className="text-caption text-neutral-500">
                            {t('stages.maxHint', { stage: `UL${maxStage}` })}
                        </p>
                    </div>

                    <div className="overflow-x-auto">
                        <table className="w-full min-w-max text-body">
                            <thead>
                                <tr className="border-b border-neutral-200">
                                    <th className="py-2 pe-4 text-start font-medium text-neutral-600">
                                        {t('stages.what')}
                                    </th>
                                    {stageNumbers.map((n) => (
                                        <th key={n} className="p-2 text-center">
                                            <AbsenceStageBadge stage={`UL${n}`} />
                                        </th>
                                    ))}
                                </tr>
                            </thead>
                            <tbody>
                                {STAGE_ROWS.map((row) => (
                                    <tr key={row} className="border-b border-neutral-100">
                                        <td className="py-2 pe-4 text-neutral-700">
                                            <div>{t(`stages.rows.${row}`)}</div>
                                            <div className="text-caption text-neutral-500">
                                                {t(`stages.rowHints.${row}`)}
                                            </div>
                                        </td>
                                        {stageNumbers.map((n) => (
                                            <td key={n} className="p-2 text-center">
                                                <Checkbox
                                                    aria-label={`${t(`stages.rows.${row}`)} · UL${n}`}
                                                    checked={s[row].includes(n)}
                                                    onCheckedChange={(v) =>
                                                        patch({
                                                            [row]: toggleStage(
                                                                s[row],
                                                                n,
                                                                v === true
                                                            ),
                                                        })
                                                    }
                                                />
                                            </td>
                                        ))}
                                    </tr>
                                ))}
                            </tbody>
                        </table>
                    </div>

                    <div className="flex items-center gap-3">
                        <Switch
                            id="absence-first-class"
                            checked={s.first_class_alert}
                            onCheckedChange={(v) => patch({ first_class_alert: v })}
                        />
                        <Label htmlFor="absence-first-class" className="cursor-pointer">
                            {t('stages.firstClass')}
                        </Label>
                    </div>

                    <div className="space-y-1">
                        <Label htmlFor="absence-minutes">{t('timing.label')}</Label>
                        <MyInput
                            id="absence-minutes"
                            inputType="number"
                            input={minutesText}
                            onChangeFunction={(e) => {
                                setMinutesText(e.target.value);
                                setDirty(true);
                            }}
                            className="w-full sm:w-32"
                        />
                        <p className="text-caption text-neutral-500">{t('timing.hint')}</p>
                    </div>
                </CardContent>
            </Card>

            {/* ── 14-day rule ───────────────────────────────────────────── */}
            <Card>
                <CardHeader>
                    <CardTitle className="flex items-center gap-2">
                        <WarningCircle className="size-5 text-primary-500" />
                        {t('risk.title')}
                    </CardTitle>
                    <CardDescription>{t('risk.description')}</CardDescription>
                </CardHeader>
                <CardContent className="space-y-4">
                    <div className="space-y-1">
                        <Label htmlFor="absence-risk-days">{t('risk.days')}</Label>
                        <MyInput
                            id="absence-risk-days"
                            inputType="number"
                            input={riskText}
                            onChangeFunction={(e) => {
                                setRiskText(e.target.value);
                                setDirty(true);
                            }}
                            className="w-full sm:w-32"
                        />
                        <p className="text-caption text-neutral-500">{t('risk.daysHint')}</p>
                    </div>
                    <RadioGroup
                        value={s.risk_action}
                        onValueChange={(v) =>
                            patch({ risk_action: v === 'AUTO' ? 'AUTO' : 'ALERT' })
                        }
                        className="space-y-2"
                        disabled={clampInt(riskText, 0, 120, 14) === 0}
                    >
                        {(['ALERT', 'AUTO'] as const).map((action) => (
                            <div key={action} className="flex items-start gap-2">
                                <RadioGroupItem
                                    value={action}
                                    id={`absence-risk-${action}`}
                                    className="mt-0.5"
                                />
                                <Label
                                    htmlFor={`absence-risk-${action}`}
                                    className="cursor-pointer"
                                >
                                    <span className="block">{t(`risk.actions.${action}`)}</span>
                                    <span className="block text-caption font-normal text-neutral-500">
                                        {t(`risk.actionHints.${action}`)}
                                    </span>
                                </Label>
                            </div>
                        ))}
                    </RadioGroup>
                    {s.risk_action === 'AUTO' && !journey.isLoading && !journey.enabled && (
                        <div className="flex flex-wrap items-start gap-2 rounded-md bg-warning-50 p-3 text-caption text-warning-700 ring-1 ring-warning-200">
                            <WarningCircle className="mt-0.5 size-4 shrink-0" />
                            <span className="flex-1">{t('risk.journeyOff')}</span>
                            <MyButton
                                type="button"
                                buttonType="text"
                                scale="small"
                                onClick={() => goTo(SettingsTabs.JourneyStatus)}
                            >
                                {t('risk.journeyLink')}
                            </MyButton>
                        </div>
                    )}
                </CardContent>
            </Card>

            {/* ── Who gets staff alerts + channels ──────────────────────── */}
            <Card>
                <CardHeader>
                    <CardTitle className="flex items-center gap-2">
                        <UsersThree className="size-5 text-primary-500" />
                        {t('staff.title')}
                    </CardTitle>
                    <CardDescription>{t('staff.description')}</CardDescription>
                </CardHeader>
                <CardContent className="space-y-5">
                    <div className="flex items-center gap-3">
                        <Switch
                            id="absence-batch-teachers"
                            checked={s.staff.batch_teachers}
                            onCheckedChange={(v) =>
                                patch({ staff: { ...s.staff, batch_teachers: v } })
                            }
                        />
                        <Label htmlFor="absence-batch-teachers" className="cursor-pointer">
                            {t('staff.batchTeachers')}
                        </Label>
                    </div>
                    <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                        <div className="space-y-1">
                            <Label>{t('staff.people')}</Label>
                            <MultiSelect
                                options={staffList}
                                selected={s.staff.user_ids}
                                onChange={(ids) => patch({ staff: { ...s.staff, user_ids: ids } })}
                                placeholder={
                                    staffOptions.isLoading
                                        ? t('staff.loading')
                                        : t('staff.peoplePlaceholder')
                                }
                                checkboxes
                            />
                        </div>
                        <div className="space-y-1">
                            <Label>{t('staff.roles')}</Label>
                            <MultiSelect
                                options={roleOptions}
                                selected={s.staff.roles}
                                onChange={(roles) => patch({ staff: { ...s.staff, roles } })}
                                placeholder={
                                    staffOptions.isLoading
                                        ? t('staff.loading')
                                        : t('staff.rolesPlaceholder')
                                }
                                checkboxes
                            />
                            <p className="text-caption text-neutral-500">{t('staff.rolesHint')}</p>
                        </div>
                    </div>
                    {noStaff && <p className="text-caption text-danger-600">{t('staff.nobody')}</p>}

                    <div className="space-y-2">
                        <Label>{t('channels.label')}</Label>
                        <div className="flex flex-wrap gap-4">
                            {(['bell', 'push', 'email'] as const).map((ch) => (
                                <div key={ch} className="flex items-center gap-2">
                                    <Checkbox
                                        id={`absence-channel-${ch}`}
                                        checked={s.channels[ch]}
                                        onCheckedChange={(v) =>
                                            patch({ channels: { ...s.channels, [ch]: v === true } })
                                        }
                                    />
                                    <Label
                                        htmlFor={`absence-channel-${ch}`}
                                        className="cursor-pointer"
                                    >
                                        {t(`channels.${ch}`)}
                                    </Label>
                                </div>
                            ))}
                        </div>
                        {noChannel && (
                            <p className="text-caption text-warning-700">{t('channels.none')}</p>
                        )}
                        <p className="text-caption text-neutral-500">
                            {t('channels.whatsappNote')}
                        </p>
                    </div>
                </CardContent>
            </Card>

            <AbsenceWording
                data={messagesQuery.data}
                wording={wording}
                onChange={(key, text) => {
                    setWording((prev) => ({ ...prev, [key]: text }));
                    setDirty(true);
                }}
                isLoading={messagesQuery.isLoading}
                isError={messagesQuery.isError}
                onRetry={() => messagesQuery.refetch()}
            />

            <AbsenceWhatsAppTemplates
                data={messagesQuery.data}
                unsaved={wordingUnsaved}
                isLoading={messagesQuery.isLoading}
                isError={messagesQuery.isError}
                onRetry={() => messagesQuery.refetch()}
            />

            {/* ── Automations ───────────────────────────────────────────── */}
            <div className="flex flex-col gap-3 rounded-lg border border-primary-200 bg-primary-50 p-4 sm:flex-row sm:items-center sm:justify-between">
                <div className="space-y-2 text-body text-neutral-700">
                    <p className="flex items-start gap-2">
                        <Lightning className="mt-0.5 size-5 shrink-0 text-primary-500" />
                        <span>{t('automation.note')}</span>
                    </p>
                    {messagesQuery.data && (
                        <ul className="space-y-1 ps-7 text-caption">
                            {(['student', 'staff'] as const).map((who) => {
                                const on = messagesQuery.data[`${who}_automation`];
                                return (
                                    <li
                                        key={who}
                                        className={cn(
                                            'flex items-center gap-1.5',
                                            on ? 'text-success-700' : 'text-neutral-600'
                                        )}
                                    >
                                        {on ? (
                                            <CheckCircle className="size-4" weight="fill" />
                                        ) : (
                                            <WarningCircle className="size-4 text-warning-600" />
                                        )}
                                        {t(`automation.${who}${on ? 'On' : 'Off'}`)}
                                    </li>
                                );
                            })}
                        </ul>
                    )}
                </div>
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="medium"
                    className="shrink-0"
                    onClick={() => goTo(SettingsTabs.Automations)}
                >
                    {t('automation.open')}
                    <ArrowRight className="size-4" />
                </MyButton>
            </div>

            <AbsencePreview defaultFrom={data?.count_from || daysBefore(today, 14)} dirty={dirty} />

            <div className="sticky bottom-0 flex justify-end border-t border-neutral-200 bg-card py-3">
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

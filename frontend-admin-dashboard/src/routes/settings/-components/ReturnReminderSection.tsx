/**
 * Settings → Journey status → Return reminder: a few days before a learner comes back from a break
 * (a pause or hold with an end date, or a break / re-entry status with a next action date), the
 * institute's LEARNER_RETURN_REMINDER workflow is fired for the learner and admins get one bell
 * alert. Off by default. "Preview" is a dry run: it lists who would be reminded today and sends
 * nothing.
 */
import { useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Eye } from '@phosphor-icons/react';
import { Switch } from '@/components/ui/switch';
import { Label } from '@/components/ui/label';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { JOURNEY_STATUS_BASE } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import {
    RETURN_REMINDER_DEFAULTS,
    type JourneyReturnReminder,
} from '@/services/journey-status';

const PREVIEW_URL = `${JOURNEY_STATUS_BASE}/return-reminders/preview`;
const SHOWN = 50;

interface PreviewItem {
    user_id: string;
    full_name: string | null;
    course_label: string | null;
    return_date: string;
    days_to_return: number;
    source: 'PAUSE' | 'HOLD' | 'STATUS';
    status_label: string | null;
    already_sent: boolean;
}

interface PreviewResult {
    date: string;
    days_before: number;
    window_from: string;
    window_to: string;
    learner_workflow_active: boolean;
    count: number;
    would_send: number;
    items: PreviewItem[];
}

const fetchPreview = async (daysBefore: number): Promise<PreviewResult> => {
    const res = await authenticatedAxiosInstance.get(PREVIEW_URL, {
        params: { instituteId: getCurrentInstituteId(), daysBefore },
    });
    return res.data as PreviewResult;
};

export function ReturnReminderSection({
    value,
    onChange,
    disabled,
}: {
    value: JourneyReturnReminder | undefined;
    onChange: (next: JourneyReturnReminder) => void;
    disabled?: boolean;
}) {
    const { t } = useTranslation('settingsReturnReminder');
    const rr = { ...RETURN_REMINDER_DEFAULTS, ...(value ?? {}) };
    const set = (patch: Partial<JourneyReturnReminder>) => onChange({ ...rr, ...patch });
    const [result, setResult] = useState<PreviewResult | null>(null);
    const preview = useMutation({ mutationFn: fetchPreview, onSuccess: setResult });
    const off = disabled || !rr.enabled;

    return (
        <section className="space-y-4" aria-labelledby="journey-return-title">
            <div>
                <h3
                    id="journey-return-title"
                    className="text-title text-neutral-900"
                >
                    {t('title')}
                </h3>
                <p className="text-caption text-neutral-500">{t('hint')}</p>
            </div>
            <div className="flex items-center justify-between gap-4">
                <Label htmlFor="journey-return-enabled" className="cursor-pointer">
                    {t('toggle')}
                </Label>
                <Switch
                    id="journey-return-enabled"
                    checked={rr.enabled}
                    onCheckedChange={(v) => set({ enabled: v })}
                    disabled={disabled}
                />
            </div>
            <div className="space-y-1">
                <Label htmlFor="journey-return-days">{t('daysBefore')}</Label>
                <MyInput
                    id="journey-return-days"
                    inputType="text"
                    input={String(rr.days_before)}
                    onChangeFunction={(e) => {
                        const raw = e.target.value.trim();
                        const n = raw === '' ? 1 : Number(raw);
                        if (!Number.isInteger(n) || n < 1 || n > 30) return;
                        set({ days_before: n });
                    }}
                    disabled={off}
                    className="w-full sm:w-32"
                />
                <p className="text-caption text-neutral-500">{t('daysBeforeHint')}</p>
            </div>
            <div className="flex flex-col gap-3">
                <div className="flex items-center justify-between gap-4">
                    <Label htmlFor="journey-return-learner" className="cursor-pointer">
                        {t('notifyLearner')}
                    </Label>
                    <Switch
                        id="journey-return-learner"
                        checked={rr.notify_learner}
                        onCheckedChange={(v) => set({ notify_learner: v })}
                        disabled={off}
                    />
                </div>
                <p className="text-caption text-neutral-500">{t('notifyLearnerHint')}</p>
                <div className="flex items-center justify-between gap-4">
                    <Label htmlFor="journey-return-staff" className="cursor-pointer">
                        {t('notifyStaff')}
                    </Label>
                    <Switch
                        id="journey-return-staff"
                        checked={rr.notify_staff}
                        onCheckedChange={(v) => set({ notify_staff: v })}
                        disabled={off}
                    />
                </div>
            </div>

            <div className="space-y-3 rounded-lg border border-neutral-200 p-3">
                <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
                    <p className="text-caption text-neutral-500">{t('previewHint')}</p>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        disable={disabled || preview.isPending}
                        onClick={() => preview.mutate(rr.days_before)}
                    >
                        <Eye className="size-4" />
                        {preview.isPending ? t('previewLoading') : t('preview')}
                    </MyButton>
                </div>
                {preview.isError && (
                    <p className="text-caption text-danger-600">{t('previewFailed')}</p>
                )}
                {result && (
                    <div className="space-y-2">
                        <p className="text-body text-neutral-700">
                            {t('previewSummary', {
                                count: result.count,
                                from: result.window_from,
                                to: result.window_to,
                                send: result.would_send,
                            })}
                        </p>
                        {!result.learner_workflow_active && (
                            <p className="text-caption text-warning-700">{t('noWorkflow')}</p>
                        )}
                        {result.items.length > 0 && (
                            <ul className="max-h-72 divide-y divide-neutral-100 overflow-y-auto rounded-md border border-neutral-100">
                                {result.items.slice(0, SHOWN).map((i) => (
                                    <li
                                        key={`${i.user_id}-${i.course_label ?? ''}-${i.return_date}`}
                                        className="flex flex-col gap-0.5 p-2 text-caption sm:flex-row sm:items-center sm:gap-3"
                                    >
                                        <span className="font-medium text-neutral-800">
                                            {i.full_name || t('unknownLearner')}
                                        </span>
                                        <span className="text-neutral-500">
                                            {i.course_label || t('allCourses')}
                                        </span>
                                        <span className="text-neutral-500">
                                            {t(`source.${i.source}`, {
                                                status: i.status_label ?? '',
                                            })}
                                        </span>
                                        <span className="text-neutral-700 sm:ms-auto">
                                            {t('returnsOn', { date: i.return_date })}
                                            {i.already_sent ? ` · ${t('alreadySent')}` : ''}
                                        </span>
                                    </li>
                                ))}
                            </ul>
                        )}
                        {result.items.length > SHOWN && (
                            <p className="text-caption text-neutral-500">
                                {t('more', { count: result.items.length - SHOWN })}
                            </p>
                        )}
                    </div>
                )}
            </div>
        </section>
    );
}

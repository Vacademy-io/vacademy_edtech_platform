import { useEffect, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { Checkbox } from '@/components/ui/checkbox';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { rescheduleClassDate } from '../-services/reschedule-date';
import {
    buildMoveBody,
    checkMove,
    defaultsFor,
    type CurrentSlot,
    type MoveForm,
} from '../-utils/rescheduleDate';

interface RescheduleDateDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    scheduleId: string;
    current: CurrentSlot;
    onSuccess?: () => void;
}

/** Moves one date of a recurring class to another date or time. The rest of the series stays. */
export default function RescheduleDateDialog({
    open,
    onOpenChange,
    scheduleId,
    current,
    onSuccess,
}: RescheduleDateDialogProps) {
    const { t } = useTranslation('studyLibraryLiveSessionCard');
    const queryClient = useQueryClient();
    const [form, setForm] = useState<MoveForm>(() => defaultsFor(current));
    const [saving, setSaving] = useState(false);

    useEffect(() => {
        if (open) {
            setForm(defaultsFor(current));
            setSaving(false);
        }
    }, [open, current.meeting_date, current.start_time, current.last_entry_time]);

    const problem = checkMove(form, current);
    const problemText =
        problem === 'length'
            ? t('reschedule.problem.length')
            : problem === 'same'
              ? t('reschedule.problem.same')
              : null;

    const save = async () => {
        if (problem) return;
        setSaving(true);
        try {
            await rescheduleClassDate(buildMoveBody(scheduleId, form));
            await Promise.all(
                ['liveSessions', 'upcomingSessions', 'pastSessions', 'draftSessions', 'sessionSearch'].map(
                    (key) => queryClient.invalidateQueries({ queryKey: [key] })
                )
            );
            toast.success(t('reschedule.saved'));
            onOpenChange(false);
            onSuccess?.();
        } catch (error) {
            const message = (error as { response?: { data?: { ex?: string } } })?.response?.data?.ex;
            toast.error(message || t('reschedule.failed'));
        } finally {
            setSaving(false);
        }
    };

    return (
        <MyDialog
            open={open}
            onOpenChange={onOpenChange}
            heading={t('reschedule.title')}
            className="w-fit max-w-md"
        >
            <div className="flex flex-col gap-4 p-4">
                <p className="text-sm text-neutral-600">{t('reschedule.onlyThisDate')}</p>
                <div className="flex flex-col gap-1">
                    <Label htmlFor="reschedule-date">{t('reschedule.date')}</Label>
                    <Input
                        id="reschedule-date"
                        type="date"
                        value={form.date}
                        onChange={(e) => setForm({ ...form, date: e.target.value })}
                        disabled={saving}
                    />
                </div>
                <div className="flex gap-3">
                    <div className="flex flex-1 flex-col gap-1">
                        <Label htmlFor="reschedule-time">{t('reschedule.startTime')}</Label>
                        <Input
                            id="reschedule-time"
                            type="time"
                            value={form.time}
                            onChange={(e) => setForm({ ...form, time: e.target.value })}
                            disabled={saving}
                        />
                    </div>
                    <div className="flex flex-1 flex-col gap-1">
                        <Label htmlFor="reschedule-minutes">{t('reschedule.minutes')}</Label>
                        <Input
                            id="reschedule-minutes"
                            type="number"
                            min={1}
                            value={form.minutes}
                            onChange={(e) => setForm({ ...form, minutes: e.target.value })}
                            disabled={saving}
                        />
                    </div>
                </div>
                <label className="flex items-start gap-2 rounded-md border border-neutral-200 bg-neutral-50 px-3 py-2 text-sm">
                    <Checkbox
                        checked={form.notify}
                        onCheckedChange={(v) => setForm({ ...form, notify: !!v })}
                        disabled={saving}
                        className={`mt-0.5 size-4 rounded-sm border-2 shadow-none ${
                            form.notify ? 'border-none bg-primary-500 text-white' : ''
                        }`}
                    />
                    <span>
                        <span className="font-medium text-neutral-800">{t('reschedule.notify')}</span>
                        <span className="block text-xs text-neutral-500">
                            {t('reschedule.notifyHint')}
                        </span>
                    </span>
                </label>
                {problemText && <p className="text-xs text-danger-600">{problemText}</p>}
                <div className="flex justify-end gap-4 border-t pt-4">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        onClick={() => !saving && onOpenChange(false)}
                        disable={saving}
                    >
                        {t('reschedule.cancel')}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="primary"
                        onClick={save}
                        disable={saving || !!problem}
                    >
                        {saving ? t('reschedule.saving') : t('reschedule.save')}
                    </MyButton>
                </div>
            </div>
        </MyDialog>
    );
}

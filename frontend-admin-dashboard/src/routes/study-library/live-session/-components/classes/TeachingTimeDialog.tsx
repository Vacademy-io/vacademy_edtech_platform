import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import { apiMessage } from '@/services/class-timetable';
import {
    TEACHER_REPORT_KEY,
    correctTeachingTime,
    type TeachingRecord,
} from '@/services/teacher-report';
import { shortDate, timeRange } from './timetable-utils';

/** An admin enters how long a teacher really taught, with the reason. */
export function TeachingTimeDialog({
    record,
    onClose,
}: {
    record: TeachingRecord;
    onClose: () => void;
}) {
    const { t } = useTranslation('teacherReport');
    const queryClient = useQueryClient();
    const [minutes, setMinutes] = useState(String(record.taughtMinutes ?? record.scheduledMinutes));
    const [reason, setReason] = useState(record.correctionReason ?? '');
    const valid = /^\d{1,4}$/.test(minutes) && Number(minutes) <= 1440 && !!reason.trim();

    const save = useMutation({
        mutationFn: (change: { minutes: number | null; reason: string }) =>
            correctTeachingTime({
                scheduleId: record.scheduleId,
                userId: record.teacher.id,
                ...change,
            }),
        onSuccess: () => {
            queryClient.invalidateQueries({ queryKey: [TEACHER_REPORT_KEY] });
            toast.success(t('correct.saved'));
            onClose();
        },
        onError: (error) => toast.error(apiMessage(error) ?? t('correct.failed')),
    });

    return (
        <MyDialog
            open
            onOpenChange={(open) => !open && onClose()}
            heading={t('correct.title')}
            footer={
                <div className="flex w-full flex-wrap justify-end gap-3">
                    {record.basis === 'CORRECTED' && (
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            disable={save.isPending}
                            onClick={() =>
                                save.mutate({ minutes: null, reason: t('correct.removedReason') })
                            }
                        >
                            {t('correct.remove')}
                        </MyButton>
                    )}
                    <MyButton
                        type="button"
                        disable={!valid || save.isPending}
                        onClick={() =>
                            save.mutate({ minutes: Number(minutes), reason: reason.trim() })
                        }
                    >
                        {t('correct.save')}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-4">
                <p className="text-body font-semibold text-neutral-700">
                    {record.teacher.name || t('noName')}, {record.title}, {shortDate(record.date)},{' '}
                    {timeRange(record)}
                </p>
                <p className="text-body text-neutral-500">{t('correct.intro')}</p>
                <MyInput
                    inputType="number"
                    label={t('correct.minutes')}
                    input={minutes}
                    onChangeFunction={(e) => setMinutes(e.target.value)}
                />
                <MyInput
                    inputType="text"
                    label={t('correct.reason')}
                    inputPlaceholder={t('correct.reasonPlaceholder')}
                    input={reason}
                    onChangeFunction={(e) => setReason(e.target.value)}
                />
            </div>
        </MyDialog>
    );
}

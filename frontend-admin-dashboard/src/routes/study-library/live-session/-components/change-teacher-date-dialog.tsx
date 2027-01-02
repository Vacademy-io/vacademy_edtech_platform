import { useEffect, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Label } from '@/components/ui/label';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import {
    apiMessage,
    changeClassDate,
    isClashRefusal,
    type DateChange,
} from '@/services/class-timetable';
import { InstructorPicker } from './InstructorPicker';
import { backToSeriesTeachers, buildTeacherChange } from '../-utils/teacherForDate';

interface ChangeTeacherDateDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    scheduleId: string;
    /** The teachers this date has now: the series' own, or the substitute already chosen. */
    currentTeacherIds: string[];
    /** True when a substitute is already set for this date. */
    substituted: boolean;
}

/** Another teacher for one date; the rest of the series keeps its own teachers. */
export default function ChangeTeacherDateDialog({
    open,
    onOpenChange,
    scheduleId,
    currentTeacherIds,
    substituted,
}: ChangeTeacherDateDialogProps) {
    const { t } = useTranslation('studyLibraryLiveSessionCard');
    const queryClient = useQueryClient();
    const [teachers, setTeachers] = useState<string[]>(currentTeacherIds);
    const [reason, setReason] = useState('');
    const [clash, setClash] = useState<string | null>(null);
    const [overrideReason, setOverrideReason] = useState('');
    const [saving, setSaving] = useState(false);
    const idsKey = currentTeacherIds.join(',');

    useEffect(() => {
        if (open) {
            setTeachers(currentTeacherIds);
            setReason('');
            setClash(null);
            setOverrideReason('');
            setSaving(false);
        }
    }, [open, idsKey]);

    const change = buildTeacherChange(currentTeacherIds, teachers, reason);

    const send = async (body: DateChange) => {
        setSaving(true);
        try {
            await changeClassDate(scheduleId, body);
            await Promise.all(
                ['liveSessions', 'upcomingSessions', 'pastSessions', 'sessionSearch', 'class-timetable'].map(
                    (key) => queryClient.invalidateQueries({ queryKey: [key] })
                )
            );
            toast.success(t('teacher.saved'));
            onOpenChange(false);
        } catch (error) {
            if (isClashRefusal(error)) {
                setClash(apiMessage(error) ?? t('teacher.clash'));
            } else {
                toast.error(apiMessage(error) ?? t('teacher.failed'));
            }
        } finally {
            setSaving(false);
        }
    };

    return (
        <MyDialog
            open={open}
            onOpenChange={onOpenChange}
            heading={t('teacher.title')}
            className="w-fit max-w-md"
        >
            <div className="flex flex-col gap-4 p-4">
                <p className="text-sm text-neutral-600">{t('teacher.onlyThisDate')}</p>
                <div className="flex flex-col gap-1">
                    <Label>{t('teacher.label')}</Label>
                    <InstructorPicker
                        instituteId={getCurrentInstituteId() ?? ''}
                        value={teachers}
                        onChange={setTeachers}
                        disabled={saving}
                    />
                </div>
                <MyInput
                    inputType="text"
                    label={t('teacher.reason')}
                    inputPlaceholder={t('teacher.reasonPlaceholder')}
                    input={reason}
                    onChangeFunction={(e) => setReason(e.target.value)}
                />
                {clash && (
                    <div className="flex flex-col gap-3 rounded-md border border-danger-200 bg-danger-50 p-3">
                        <p className="text-sm text-danger-600">{clash}</p>
                        <MyInput
                            inputType="text"
                            label={t('teacher.clashReason')}
                            input={overrideReason}
                            onChangeFunction={(e) => setOverrideReason(e.target.value)}
                        />
                    </div>
                )}
                <div className="flex flex-wrap justify-end gap-3 border-t pt-4">
                    {substituted && (
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            disable={saving}
                            onClick={() => send(backToSeriesTeachers())}
                        >
                            {t('teacher.regular')}
                        </MyButton>
                    )}
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        disable={saving}
                        onClick={() => onOpenChange(false)}
                    >
                        {t('reschedule.cancel')}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="primary"
                        disable={saving || !change || (!!clash && !overrideReason.trim())}
                        onClick={() =>
                            change &&
                            send({
                                ...change,
                                clashOverrideReason: clash ? overrideReason.trim() : undefined,
                            })
                        }
                    >
                        {saving ? t('reschedule.saving') : t('teacher.save')}
                    </MyButton>
                </div>
            </div>
        </MyDialog>
    );
}

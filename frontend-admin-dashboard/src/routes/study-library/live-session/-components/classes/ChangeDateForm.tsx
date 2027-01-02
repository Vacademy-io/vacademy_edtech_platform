import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { MyRadioButton } from '@/components/design-system/radio';
import { Label } from '@/components/ui/label';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import {
    apiMessage,
    changeClassDate,
    isClashRefusal,
    type DateChange,
    type DeliveryMode,
    type TimetableClass,
} from '@/services/class-timetable';
import { InstructorPicker } from '../InstructorPicker';
import { RoomSelect } from './RoomSelect';

const MODES: DeliveryMode[] = ['IN_PERSON', 'ONLINE', 'BOTH'];
const sameIds = (a: string[], b: string[]) => a.length === b.length && a.every((id) => b.includes(id));

/** Another teacher, room or mode for one date; the rest of the series is not touched. */
export function ChangeDateForm({
    item,
    onChanged,
}: {
    item: TimetableClass;
    onChanged: (item: TimetableClass) => void;
}) {
    const { t } = useTranslation('classTimetable');
    const queryClient = useQueryClient();
    const currentTeachers = item.teachers.map((teacher) => teacher.id);
    const [teachers, setTeachers] = useState(currentTeachers);
    const [mode, setMode] = useState<DeliveryMode>(item.deliveryMode);
    const [venueId, setVenueId] = useState(item.venue?.id ?? '');
    const [reason, setReason] = useState('');
    const [clash, setClash] = useState<string | null>(null);
    const [overrideReason, setOverrideReason] = useState('');

    const save = useMutation({
        mutationFn: (change: DateChange) => changeClassDate(item.scheduleId, change),
        onSuccess: (changed) => {
            queryClient.invalidateQueries({ queryKey: ['class-timetable'] });
            toast.success(t('change.saved'));
            onChanged(changed);
        },
        onError: (error) => {
            if (isClashRefusal(error)) setClash(apiMessage(error) ?? t('clash.refused'));
            else toast.error(apiMessage(error) ?? t('common.failed'));
        },
    });

    const change: DateChange = {
        ...(sameIds(teachers, currentTeachers) ? {} : { teacherUserIds: teachers }),
        ...(mode === item.deliveryMode ? {} : { deliveryMode: mode }),
        ...(mode === 'ONLINE' || venueId === (item.venue?.id ?? '') ? {} : { venueId }),
    };
    const nothing = !Object.keys(change).length;

    return (
        <div className="flex flex-col gap-5">
            <p className="text-caption text-neutral-500">{t('change.onlyThisDate')}</p>
            <div className="flex flex-col gap-2">
                <Label>{t('change.teacher')}</Label>
                <InstructorPicker
                    instituteId={getCurrentInstituteId() ?? ''}
                    value={teachers}
                    onChange={setTeachers}
                />
            </div>
            <div className="flex flex-col gap-2">
                <Label>{t('place.title')}</Label>
                <MyRadioButton
                    name="date-mode"
                    value={mode}
                    onChange={(value) => setMode(value as DeliveryMode)}
                    options={MODES.map((value) => ({ value, label: t(`mode.${value}`) }))}
                    className="flex flex-col gap-3 sm:flex-row"
                />
                {mode !== 'ONLINE' && <RoomSelect inModal value={venueId} onChange={setVenueId} />}
            </div>
            <MyInput
                inputType="text"
                label={t('change.reason')}
                inputPlaceholder={t('change.reasonPlaceholder')}
                input={reason}
                onChangeFunction={(e) => setReason(e.target.value)}
            />
            {clash && (
                <div className="flex flex-col gap-3 rounded-md border border-danger-200 bg-danger-50 p-3">
                    <p className="text-body text-danger-600">{clash}</p>
                    <MyInput
                        inputType="text"
                        label={t('clash.reasonLabel')}
                        input={overrideReason}
                        onChangeFunction={(e) => setOverrideReason(e.target.value)}
                    />
                </div>
            )}
            <div className="flex flex-wrap justify-end gap-2">
                {item.substituted && (
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        disable={save.isPending}
                        onClick={() => save.mutate({ teacherUserIds: [] })}
                    >
                        {t('change.regularTeacher')}
                    </MyButton>
                )}
                <MyButton
                    type="button"
                    disable={nothing || save.isPending || (!!clash && !overrideReason.trim())}
                    onClick={() =>
                        save.mutate({
                            ...change,
                            reason: reason.trim() || undefined,
                            clashOverrideReason: clash ? overrideReason.trim() : undefined,
                        })
                    }
                >
                    {clash ? t('clash.saveAnyway') : t('common.save')}
                </MyButton>
            </div>
        </div>
    );
}

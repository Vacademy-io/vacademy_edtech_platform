import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Confetti } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import {
    AlertDialog,
    AlertDialogAction,
    AlertDialogCancel,
    AlertDialogContent,
    AlertDialogDescription,
    AlertDialogFooter,
    AlertDialogHeader,
    AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { Checkbox } from '@/components/ui/checkbox';
import { apiMessage, cancelHolidayClasses, type ClassHoliday } from '@/services/class-timetable';

interface Props {
    holiday: ClassHoliday;
    instituteId: string;
    canCancel: boolean;
    upcoming: boolean;
}

/** A holiday on the timetable, with a way to cancel the classes still planned on it. */
export function HolidayBanner({ holiday, instituteId, canCancel, upcoming }: Props) {
    const { t } = useTranslation('classTimetable');
    const queryClient = useQueryClient();
    const [asking, setAsking] = useState(false);
    const [notify, setNotify] = useState(true);
    const cancel = useMutation({
        mutationFn: () =>
            cancelHolidayClasses({ instituteId, date: holiday.date, notifyStudents: notify }),
        onSuccess: (count) => {
            toast.success(t('holiday.cancelled', { count }));
            void queryClient.invalidateQueries({ queryKey: ['class-timetable'] });
            void queryClient.invalidateQueries({ queryKey: ['class-holidays'] });
            setAsking(false);
        },
        onError: (error) => toast.error(apiMessage(error) ?? t('common.failed')),
    });
    return (
        <div className="flex flex-col gap-1 rounded-md bg-warning-50 p-2 text-caption text-warning-700">
            <span className="flex items-center gap-1 font-semibold">
                <Confetti /> {holiday.name}
            </span>
            {holiday.classes > 0 && (
                <span>{t('holiday.stillPlanned', { count: holiday.classes })}</span>
            )}
            {holiday.classes > 0 && canCancel && upcoming && (
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="small"
                    onClick={() => setAsking(true)}
                >
                    {t('holiday.cancel')}
                </MyButton>
            )}
            <AlertDialog open={asking} onOpenChange={setAsking}>
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>
                            {t('holiday.confirmTitle', { count: holiday.classes })}
                        </AlertDialogTitle>
                        <AlertDialogDescription>
                            {t('holiday.confirmBody', { name: holiday.name })}
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <label className="flex items-center gap-2 text-body text-neutral-700">
                        <Checkbox checked={notify} onCheckedChange={(v) => setNotify(v === true)} />
                        {t('holiday.notify')}
                    </label>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{t('common.cancel')}</AlertDialogCancel>
                        <AlertDialogAction
                            disabled={cancel.isPending}
                            onClick={(e) => {
                                e.preventDefault();
                                cancel.mutate();
                            }}
                        >
                            {t('holiday.cancelConfirm')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </div>
    );
}

import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import {
    apiMessage,
    getRollCall,
    saveRollCall,
    type RollCallEntry,
    type RollCallStatus,
} from '@/services/class-timetable';
import { changedEntries, markRestPresent, withStatus } from './timetable-utils';

const STATUSES: RollCallStatus[] = ['PRESENT', 'LATE', 'ABSENT', 'LEAVE'];
const SELECTED: Record<RollCallStatus, string> = {
    PRESENT: 'border-success-400 bg-success-100 text-success-600',
    LATE: 'border-warning-400 bg-warning-100 text-warning-600',
    ABSENT: 'border-danger-400 bg-danger-100 text-danger-600',
    LEAVE: 'border-neutral-400 bg-neutral-100 text-neutral-600',
};

export function RollCallPanel({ scheduleId }: { scheduleId: string }) {
    const { t } = useTranslation('classTimetable');
    const queryClient = useQueryClient();
    const key = ['class-roll-call', scheduleId];
    const roll = useQuery({
        queryKey: key,
        queryFn: () => getRollCall(scheduleId),
        // A refetch must not wipe marks the teacher has not saved yet.
        refetchOnWindowFocus: false,
    });
    const [entries, setEntries] = useState<RollCallEntry[]>([]);
    const saved = roll.data?.entries;
    useEffect(() => {
        if (saved) setEntries(saved);
    }, [saved]);

    const save = useMutation({
        mutationFn: (changes: RollCallEntry[]) => saveRollCall(scheduleId, changes),
        onSuccess: (fresh) => {
            queryClient.setQueryData(key, fresh);
            queryClient.invalidateQueries({ queryKey: ['class-timetable'] });
            toast.success(t('rollCall.saved'));
        },
        onError: (error) => toast.error(apiMessage(error) ?? t('common.failed')),
    });

    if (roll.isLoading) return <Skeleton className="h-64 rounded-md" />;
    if (roll.isError) {
        return (
            <p className="text-body text-danger-600">
                {apiMessage(roll.error) ?? t('rollCall.loadFailed')}
            </p>
        );
    }
    if (!entries.length) {
        return <p className="text-body text-neutral-500">{t('rollCall.empty')}</p>;
    }

    const changes = changedEntries(saved ?? [], entries);
    const unmarked = entries.filter((e) => !e.status).length;
    const update = (next: RollCallEntry) =>
        setEntries((all) => all.map((e) => (e.userId === next.userId ? next : e)));

    return (
        <div className="flex flex-col gap-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
                <p className="text-body text-neutral-600">
                    {t('rollCall.summary', { count: entries.length, unmarked })}
                </p>
                <MyButton
                    type="button"
                    buttonType="secondary"
                    disable={!unmarked}
                    onClick={() => setEntries(markRestPresent)}
                >
                    {t('rollCall.restPresent')}
                </MyButton>
            </div>
            <ul className="divide-y divide-neutral-100">
                {entries.map((entry) => (
                    <li key={entry.userId} className="flex flex-col gap-2 py-3 sm:flex-row sm:flex-wrap sm:items-center sm:justify-between">
                        <span className="text-body text-neutral-700">
                            {entry.name || t('rollCall.noName')}
                        </span>
                        <div className="flex flex-wrap items-center gap-2">
                            <div
                                role="radiogroup"
                                aria-label={entry.name ?? ''}
                                className="flex flex-wrap gap-1"
                            >
                                {STATUSES.map((status) => (
                                    <button
                                        key={status}
                                        type="button"
                                        role="radio"
                                        aria-checked={entry.status === status}
                                        onClick={() => update(withStatus(entry, status))}
                                        className={cn(
                                            'h-9 rounded-md border px-3 text-caption',
                                            entry.status === status
                                                ? SELECTED[status]
                                                : 'border-neutral-200 text-neutral-500 hover:bg-neutral-50'
                                        )}
                                    >
                                        {t(`rollCall.status.${status}`)}
                                    </button>
                                ))}
                            </div>
                            {entry.status === 'LATE' && (
                                <label className="flex items-center gap-2 text-caption text-neutral-500">
                                    <MyInput
                                        inputType="number"
                                        className="w-20 sm:w-20"
                                        input={String(entry.lateMinutes ?? '')}
                                        onChangeFunction={(e) =>
                                            update({
                                                ...entry,
                                                lateMinutes: Math.min(
                                                    600,
                                                    Math.max(0, Math.round(Number(e.target.value)))
                                                ),
                                            })
                                        }
                                    />
                                    {t('rollCall.minutesLate')}
                                </label>
                            )}
                        </div>
                    </li>
                ))}
            </ul>
            <div className="sticky -bottom-6 -mb-6 flex justify-end border-t border-neutral-100 bg-white pb-6 pt-3">
                <MyButton
                    type="button"
                    disable={!changes.length || save.isPending}
                    onClick={() => save.mutate(changes)}
                >
                    {save.isPending ? t('common.saving') : t('rollCall.save')}
                </MyButton>
            </div>
        </div>
    );
}

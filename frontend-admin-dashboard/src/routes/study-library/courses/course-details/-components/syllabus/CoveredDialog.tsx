import { useEffect, useMemo, useState } from 'react';
import { toast } from 'sonner';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Checkbox } from '@/components/ui/checkbox';
import { Skeleton } from '@/components/ui/skeleton';
import { Textarea } from '@/components/ui/textarea';
import {
    fetchCoveredToday,
    markTaught,
    syllabusError,
    syllabusKeys,
    type SuggestedPortion,
} from '@/services/syllabus-tracking';
import { fmtDate, fmtRange, isoToday } from './format';

interface Props {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    packageSessionId: string;
    /** A held class to mark; without one, the teacher picks the date (offline or outside Vacademy). */
    classInfo?: { scheduleId: string; date: string; title: string | null } | null;
}

/**
 * "Covered today": the portions planned for this week (or class) come ticked, so a class that went
 * to plan takes one tap. Earlier untaught portions and the next few are listed unticked.
 */
export function CoveredDialog({ open, onOpenChange, packageSessionId, classInfo }: Props) {
    const queryClient = useQueryClient();
    const [date, setDate] = useState(classInfo?.date ?? isoToday());
    const [picked, setPicked] = useState<Set<string>>(new Set());
    const [note, setNote] = useState('');
    const scheduleId = classInfo?.scheduleId ?? '';

    useEffect(() => {
        if (open) setDate(classInfo?.date ?? isoToday());
    }, [open, classInfo?.date]);

    const query = useQuery({
        queryKey: syllabusKeys.covered(packageSessionId, date, scheduleId),
        queryFn: () => fetchCoveredToday(packageSessionId, date, scheduleId || undefined),
        enabled: open && !!date,
        staleTime: 0,
    });

    useEffect(() => {
        if (!query.data) return;
        const ids = new Set<string>();
        query.data.this_class.forEach((p) => ids.add(p.id));
        // A class that was already saved shows what was saved, not today's suggestion.
        if (!query.data.marked) query.data.planned.forEach((p) => ids.add(p.id));
        setPicked(ids);
        setNote(query.data.note ?? '');
    }, [query.data]);

    const save = useMutation({
        mutationFn: () =>
            markTaught({
                package_session_id: packageSessionId,
                session_schedule_id: scheduleId || null,
                taught_on: scheduleId ? null : date,
                portion_ids: [...picked],
                note: scheduleId ? note : null,
            }),
        onSuccess: (r) => {
            queryClient.invalidateQueries({ queryKey: syllabusKeys.all });
            const parts = [`${r.added} marked`];
            if (r.removed) parts.push(`${r.removed} unmarked`);
            if (r.already_taught) parts.push(`${r.already_taught} were already marked in another class`);
            toast.success(picked.size === 0 ? 'Saved: nothing covered in this class' : `Saved. ${parts.join(', ')}.`);
            onOpenChange(false);
        },
        onError: (e) => toast.error(syllabusError(e, 'Could not save what was covered')),
    });

    const toggle = (id: string) =>
        setPicked((prev) => {
            const next = new Set(prev);
            if (next.has(id)) next.delete(id);
            else next.add(id);
            return next;
        });

    const groups = useMemo(() => {
        const d = query.data;
        if (!d) return [];
        return [
            { key: 'this', title: 'Marked in this class', items: d.this_class },
            {
                key: 'planned',
                title: `Planned for ${fmtRange(d.period_start, d.period_end)}`,
                items: d.planned,
            },
            { key: 'earlier', title: 'Earlier, not yet taught', items: d.earlier },
            { key: 'next', title: 'Next in the syllabus', items: d.next },
        ].filter((g) => g.items.length > 0);
    }, [query.data]);

    const heading = classInfo
        ? `What was covered · ${fmtDate(classInfo.date)}${classInfo.title ? ` · ${classInfo.title}` : ''}`
        : 'Mark what was covered';

    return (
        <MyDialog
            heading={heading}
            open={open}
            onOpenChange={onOpenChange}
            dialogWidth="max-w-2xl"
            footerLeft={
                <span className="text-caption text-neutral-500">
                    {picked.size} {picked.size === 1 ? 'portion' : 'portions'} ticked
                </span>
            }
            footer={
                <div className="flex justify-end gap-3">
                    <MyButton buttonType="secondary" onClick={() => onOpenChange(false)}>
                        Cancel
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        disable={save.isPending || query.isLoading || query.isError}
                        onClick={() => save.mutate()}
                    >
                        {save.isPending ? 'Saving…' : 'Save'}
                    </MyButton>
                </div>
            }
        >
            <div className="space-y-4">
                {!classInfo && (
                    <div className="space-y-1">
                        <MyInput
                            inputType="date"
                            label="Date taught"
                            required
                            input={date}
                            onChangeFunction={(e) => setDate(e.target.value)}
                        />
                        <p className="text-caption text-neutral-500">
                            For a class held offline or outside Vacademy.
                        </p>
                    </div>
                )}
                {query.isLoading && (
                    <div className="space-y-2">
                        <Skeleton className="h-6 w-1/2" />
                        <Skeleton className="h-10 w-full" />
                        <Skeleton className="h-10 w-full" />
                    </div>
                )}
                {query.isError && (
                    <div className="rounded-md border border-danger-200 bg-danger-50 p-3 text-body text-danger-700">
                        {syllabusError(query.error, 'Could not load the plan for this date')}
                        <MyButton buttonType="text" scale="small" onClick={() => query.refetch()}>
                            Try again
                        </MyButton>
                    </div>
                )}
                {query.data && groups.length === 0 && (
                    <p className="rounded-md border border-dashed border-neutral-300 p-4 text-center text-body text-neutral-500">
                        Every portion of this syllabus is already marked taught.
                    </p>
                )}
                {groups.map((g) => (
                    <PortionGroup key={g.key} title={g.title} items={g.items} picked={picked} onToggle={toggle} />
                ))}
                {classInfo && query.data && (
                    <div className="space-y-1">
                        <label htmlFor="class-note" className="text-subtitle text-neutral-700">
                            Class note (optional)
                        </label>
                        <Textarea
                            id="class-note"
                            value={note}
                            onChange={(e) => setNote(e.target.value)}
                            placeholder="Anything worth remembering about this class"
                            rows={3}
                        />
                    </div>
                )}
            </div>
        </MyDialog>
    );
}

export function PortionGroup({
    title,
    items,
    picked,
    onToggle,
}: {
    title: string;
    items: SuggestedPortion[];
    picked: Set<string>;
    onToggle: (id: string) => void;
}) {
    return (
        <section className="space-y-2">
            <h3 className="text-subtitle font-semibold text-neutral-800">{title}</h3>
            <ul className="divide-y divide-neutral-100 rounded-md border border-neutral-200">
                {items.map((p) => (
                    <li key={p.id}>
                        <label className="flex cursor-pointer items-start gap-3 p-3 hover:bg-neutral-50">
                            <Checkbox
                                checked={picked.has(p.id)}
                                onCheckedChange={() => onToggle(p.id)}
                                className="mt-0.5"
                            />
                            <span className="flex-1">
                                <span className="block text-body text-neutral-800">{p.text}</span>
                                <span className="block text-caption text-neutral-500">
                                    {p.unit}
                                    {p.due ? ` · due ${fmtDate(p.due, true)}` : ''}
                                </span>
                            </span>
                        </label>
                    </li>
                ))}
            </ul>
        </section>
    );
}

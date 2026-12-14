import { useEffect, useMemo, useState } from 'react';
import { toast } from 'sonner';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { Checkbox } from '@/components/ui/checkbox';
import { Skeleton } from '@/components/ui/skeleton';
import { Textarea } from '@/components/ui/textarea';
import {
    fetchClassSheet,
    saveClassSheet,
    syllabusError,
    syllabusKeys,
    type SheetBatch,
} from '@/services/syllabus-tracking';
import { PortionGroup } from './CoveredDialog';
import { fmtDate, fmtRange, fmtTime } from './format';

interface Props {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    scheduleId: string;
}

type Picks = Record<string, Set<string>>; // batch → portion ids
type Ticks = Record<string, Set<string>>; // batch → user ids who got it

const batchLabel = (b: SheetBatch) => [b.batch_name, b.level_name].filter(Boolean).join(' · ');

/**
 * The after-class sheet for one class: what it covered, for every batch in it (a combined class is
 * saved in one go), then, for syllabi marked by the teacher, which students got it.
 */
export function ClassSheetDialog({ open, onOpenChange, scheduleId }: Props) {
    const queryClient = useQueryClient();
    const query = useQuery({
        queryKey: syllabusKeys.classSheet(scheduleId),
        queryFn: () => fetchClassSheet(scheduleId),
        enabled: open && !!scheduleId,
        staleTime: 0,
    });
    const [step, setStep] = useState<'portions' | 'students'>('portions');
    const [same, setSame] = useState(true);
    const [picks, setPicks] = useState<Picks>({});
    const [ticks, setTicks] = useState<Ticks>({});
    const [note, setNote] = useState('');

    const ready = useMemo(() => (query.data?.batches ?? []).filter((b) => b.ready), [query.data]);
    const notReady = useMemo(() => (query.data?.batches ?? []).filter((b) => !b.ready), [query.data]);
    const shareSyllabus = ready.length > 1 && new Set(ready.map((b) => b.syllabus_id)).size === 1;
    const sameList = shareSyllabus && same;

    useEffect(() => {
        if (!open) setStep('portions');
    }, [open]);

    useEffect(() => {
        const d = query.data;
        if (!d) return;
        const p: Picks = {};
        const t: Ticks = {};
        let anyNote = '';
        for (const b of d.batches) {
            if (!b.ready || !b.covered) continue;
            const ids = new Set<string>();
            b.covered.this_class.forEach((x) => ids.add(x.id));
            if (!b.covered.marked) b.covered.planned.forEach((x) => ids.add(x.id));
            p[b.package_session_id] = ids;
            if (!anyNote && b.covered.note) anyNote = b.covered.note;
            const got = new Set<string>();
            for (const s of b.students ?? []) {
                const states = Object.values(s.marks);
                if (states.length > 0) {
                    if (states.includes('DONE')) got.add(s.user_id);
                } else if (s.present || !d.attendance_taken) {
                    got.add(s.user_id);
                }
            }
            t[b.package_session_id] = got;
        }
        setPicks(p);
        setTicks(t);
        setNote(anyNote);
        // Different saved lists across batches → start with separate lists.
        const lists = Object.values(p).map((s) => [...s].sort().join(','));
        setSame(new Set(lists).size <= 1);
    }, [query.data]);

    const toggle = (psId: string, id: string) =>
        setPicks((prev) => {
            const targets = sameList ? ready.map((b) => b.package_session_id) : [psId];
            const on = !prev[psId]?.has(id);
            const next = { ...prev };
            for (const t of targets) {
                const s = new Set(next[t] ?? []);
                if (on) s.add(id);
                else s.delete(id);
                next[t] = s;
            }
            return next;
        });

    const toggleStudent = (psId: string, userId: string) =>
        setTicks((prev) => {
            const s = new Set(prev[psId] ?? []);
            if (s.has(userId)) s.delete(userId);
            else s.add(userId);
            return { ...prev, [psId]: s };
        });

    const studentBatches = ready.filter(
        (b) => b.coverage_mode === 'TEACHER_MARKS' && (picks[b.package_session_id]?.size ?? 0) > 0
    );

    const save = useMutation({
        mutationFn: () =>
            saveClassSheet({
                session_schedule_id: scheduleId,
                note: note.trim() || null,
                batches: ready.map((b) => {
                    const ps = b.package_session_id;
                    const portions = [...(picks[ps] ?? [])];
                    if (b.coverage_mode !== 'TEACHER_MARKS' || portions.length === 0) {
                        return { package_session_id: ps, portion_ids: portions };
                    }
                    const got = ticks[ps] ?? new Set<string>();
                    const students = b.students ?? [];
                    return {
                        package_session_id: ps,
                        portion_ids: portions,
                        done_user_ids: students.filter((s) => got.has(s.user_id)).map((s) => s.user_id),
                        // Only students who were there (or were marked in this class) get a "not done";
                        // an absent student's earlier catch-up stays as it was.
                        not_done_user_ids: students
                            .filter((s) => !got.has(s.user_id) && (s.present || Object.keys(s.marks).length > 0))
                            .map((s) => s.user_id),
                    };
                }),
            }),
        onSuccess: (r) => {
            queryClient.invalidateQueries({ queryKey: syllabusKeys.all });
            const total = Object.values(picks).reduce((n, s) => n + s.size, 0);
            toast.success(
                total === 0
                    ? 'Saved: nothing covered in this class'
                    : `Saved. ${r.added} marked${r.removed ? `, ${r.removed} unmarked` : ''}${r.student_marks ? `, ${r.student_marks} student marks` : ''}.`
            );
            onOpenChange(false);
        },
        onError: (e) => toast.error(syllabusError(e, 'Could not save what was covered')),
    });

    const d = query.data;
    const heading = d
        ? `What was covered · ${fmtDate(d.date)}${d.title ? ` · ${d.title}` : ''}`
        : 'What was covered';
    const onStudents = step === 'students';
    const needsStudents = studentBatches.length > 0;

    return (
        <MyDialog
            heading={heading}
            open={open}
            onOpenChange={onOpenChange}
            dialogWidth="max-w-2xl"
            footerLeft={
                d && d.start_time ? (
                    <span className="text-caption text-neutral-500">
                        {fmtTime(d.start_time)}
                        {d.end_time ? `–${fmtTime(d.end_time)}` : ''}
                    </span>
                ) : undefined
            }
            footer={
                <div className="flex justify-end gap-3">
                    {onStudents ? (
                        <MyButton buttonType="secondary" onClick={() => setStep('portions')}>
                            Back
                        </MyButton>
                    ) : (
                        <MyButton buttonType="secondary" onClick={() => onOpenChange(false)}>
                            Cancel
                        </MyButton>
                    )}
                    {!onStudents && needsStudents ? (
                        <MyButton buttonType="primary" disable={!d} onClick={() => setStep('students')}>
                            Next: students
                        </MyButton>
                    ) : (
                        <MyButton
                            buttonType="primary"
                            disable={save.isPending || !d || ready.length === 0}
                            onClick={() => save.mutate()}
                        >
                            {save.isPending ? 'Saving…' : 'Save'}
                        </MyButton>
                    )}
                </div>
            }
        >
            <div className="space-y-4">
                {query.isLoading && (
                    <div className="space-y-2">
                        <Skeleton className="h-6 w-1/2" />
                        <Skeleton className="h-10 w-full" />
                        <Skeleton className="h-10 w-full" />
                    </div>
                )}
                {query.isError && (
                    <div className="space-y-2 rounded-md border border-danger-200 bg-danger-50 p-3 text-body text-danger-700">
                        <p>{syllabusError(query.error, 'Could not load this class')}</p>
                        <MyButton buttonType="secondary" scale="small" onClick={() => query.refetch()}>
                            Try again
                        </MyButton>
                    </div>
                )}
                {d && ready.length === 0 && (
                    <p className="rounded-md border border-dashed border-neutral-300 p-4 text-body text-neutral-600">
                        No batch in this class has a syllabus plan yet. Set one up from the course&apos;s Syllabus tab.
                    </p>
                )}
                {d && !onStudents && (
                    <>
                        {shareSyllabus && (
                            <label className="flex items-center gap-2 text-body text-neutral-700">
                                <Checkbox checked={same} onCheckedChange={(v) => setSame(v === true)} />
                                Same for all {ready.length} batches
                            </label>
                        )}
                        {(sameList ? ready.slice(0, 1) : ready).map((b) => (
                            <BatchPortions
                                key={b.package_session_id}
                                batch={b}
                                title={sameList ? ready.map(batchLabel).join(', ') : batchLabel(b)}
                                showTitle={ready.length > 1}
                                picked={picks[b.package_session_id] ?? new Set()}
                                onToggle={(id) => toggle(b.package_session_id, id)}
                            />
                        ))}
                        {notReady.map((b) => (
                            <p key={b.package_session_id} className="text-caption text-neutral-500">
                                {batchLabel(b)}: {b.reason}
                            </p>
                        ))}
                        {ready.length > 0 && (
                            <div className="space-y-1">
                                <label htmlFor="class-sheet-note" className="text-subtitle text-neutral-700">
                                    Class note (optional)
                                </label>
                                <Textarea
                                    id="class-sheet-note"
                                    value={note}
                                    onChange={(e) => setNote(e.target.value)}
                                    placeholder="Anything worth remembering about this class"
                                    rows={2}
                                />
                            </div>
                        )}
                    </>
                )}
                {d && onStudents && (
                    <>
                        <p className="text-body text-neutral-600">
                            {d.attendance_taken
                                ? 'Students present are ticked. Untick anyone who did not get it.'
                                : 'No attendance for this class, so everyone is ticked. Untick anyone who did not get it.'}
                        </p>
                        {studentBatches.map((b) => (
                            <section key={b.package_session_id} className="space-y-2">
                                {studentBatches.length > 1 && (
                                    <h3 className="text-subtitle font-semibold text-neutral-800">{batchLabel(b)}</h3>
                                )}
                                <ul className="divide-y divide-neutral-100 rounded-md border border-neutral-200">
                                    {(b.students ?? []).map((s) => (
                                        <li key={s.user_id}>
                                            <label className="flex cursor-pointer items-center gap-3 p-3 hover:bg-neutral-50">
                                                <Checkbox
                                                    checked={ticks[b.package_session_id]?.has(s.user_id) ?? false}
                                                    onCheckedChange={() => toggleStudent(b.package_session_id, s.user_id)}
                                                />
                                                <span className="flex-1 text-body text-neutral-800">
                                                    {s.full_name || 'Student'}
                                                </span>
                                                <span className="text-caption text-neutral-500">
                                                    {s.present ? 'Present' : d.attendance_taken ? 'Absent' : ''}
                                                </span>
                                            </label>
                                        </li>
                                    ))}
                                </ul>
                            </section>
                        ))}
                    </>
                )}
            </div>
        </MyDialog>
    );
}

function BatchPortions({
    batch,
    title,
    showTitle,
    picked,
    onToggle,
}: {
    batch: SheetBatch;
    title: string;
    showTitle: boolean;
    picked: Set<string>;
    onToggle: (id: string) => void;
}) {
    const c = batch.covered;
    if (!c) return null;
    const groups = [
        { key: 'this', title: 'Marked in this class', items: c.this_class },
        { key: 'planned', title: `Planned for ${fmtRange(c.period_start, c.period_end)}`, items: c.planned },
        { key: 'earlier', title: 'Earlier, not yet taught', items: c.earlier },
        { key: 'next', title: 'Next in the syllabus', items: c.next },
    ].filter((g) => g.items.length > 0);
    return (
        <div className="space-y-3">
            {showTitle && <h3 className="text-title font-semibold text-neutral-800">{title}</h3>}
            {groups.length === 0 ? (
                <p className="rounded-md border border-dashed border-neutral-300 p-4 text-center text-body text-neutral-500">
                    Every portion of this syllabus is already marked taught.
                </p>
            ) : (
                groups.map((g) => (
                    <PortionGroup key={g.key} title={g.title} items={g.items} picked={picked} onToggle={onToggle} />
                ))
            )}
        </div>
    );
}

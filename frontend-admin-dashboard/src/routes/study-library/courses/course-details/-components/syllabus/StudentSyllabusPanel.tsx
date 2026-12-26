import { useState } from 'react';
import { toast } from 'sonner';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { MyButton } from '@/components/design-system/button';
import { StatusChip, type StatusType } from '@/components/design-system/status-chips';
import { Checkbox } from '@/components/ui/checkbox';
import { Skeleton } from '@/components/ui/skeleton';
import { Textarea } from '@/components/ui/textarea';
import {
    fetchStudentSyllabus,
    markLearners,
    recordReturnCheck,
    syllabusError,
    syllabusKeys,
    type StudentState,
    type StudentStatusRow,
} from '@/services/syllabus-tracking';
import { fmtDate, slotWord } from './format';

const STATE: Record<StudentState, { text: string; chip: StatusType }> = {
    ON_TRACK: { text: 'On track', chip: 'SUCCESS' },
    AHEAD: { text: 'Ahead', chip: 'SUCCESS' },
    BEHIND: { text: 'Behind', chip: 'WARNING' },
    NOT_STARTED: { text: 'Not started', chip: 'INFO' },
};

/** Journey statuses that replace the syllabus status (Paused, Suspended) rather than sit beside it. */
const journeyParts = (j: string | null) => {
    if (!j) return null;
    const [key, kind, label] = j.split('|');
    return { key: key ?? '', kind: kind ?? '', label: label || key || '' };
};

/** "Behind 6", "Temporary break · Behind 6", "Paused": the student's status in one chip. */
export function StudentStatusChip({
    row,
    slotUnit,
}: {
    row: Pick<StudentStatusRow, 'state' | 'behind' | 'behind_slots' | 'journey_status'>;
    slotUnit: 'WEEKS' | 'CLASSES';
}) {
    const j = journeyParts(row.journey_status);
    if (j && (j.kind === 'STOPPED' || j.key === 'journey_pause')) {
        return <StatusChip text={j.label} textSize="text-caption" status="INFO" showIcon={false} />;
    }
    const s = STATE[row.state];
    const text =
        row.state === 'BEHIND'
            ? `Behind ${row.behind}${row.behind_slots ? ` (${row.behind_slots} ${slotWord(slotUnit, row.behind_slots).toLowerCase()})` : ''}`
            : s.text;
    return (
        <StatusChip
            text={j && j.kind === 'BREAK' ? `${j.label} · ${text}` : text}
            textSize="text-caption"
            status={s.chip}
            showIcon={false}
        />
    );
}

interface Props {
    packageSessionId: string;
    userId: string;
    /** Show the batch's name above (the student panel lists several batches). */
    showBatch?: boolean;
    /** A batch with no syllabus or plan shows a quiet line instead of an error. */
    quietIfUnplanned?: boolean;
}

const UNPLANNED = /no syllabus|start date|not in the batch|not switched on/i;

/**
 * One student in one batch: status, the catch-up list (every due portion they have not covered,
 * oldest first) to tick off as they learn it, and the return check after a temporary break.
 */
export function StudentSyllabusPanel({ packageSessionId, userId, showBatch, quietIfUnplanned }: Props) {
    const queryClient = useQueryClient();
    const query = useQuery({
        queryKey: syllabusKeys.student(packageSessionId, userId),
        queryFn: () => fetchStudentSyllabus(packageSessionId, userId),
        enabled: !!packageSessionId && !!userId,
    });
    const [picked, setPicked] = useState<Set<string>>(new Set());
    const [note, setNote] = useState('');

    const refresh = () => {
        queryClient.invalidateQueries({ queryKey: syllabusKeys.student(packageSessionId, userId) });
        queryClient.invalidateQueries({ queryKey: syllabusKeys.students(packageSessionId) });
    };

    const tick = useMutation({
        mutationFn: () =>
            markLearners({
                package_session_id: packageSessionId,
                portion_ids: [...picked],
                done_user_ids: [userId],
                not_done_user_ids: [],
            }),
        onSuccess: () => {
            toast.success(`${picked.size} ${picked.size === 1 ? 'portion' : 'portions'} caught up`);
            setPicked(new Set());
            refresh();
        },
        onError: (e) => toast.error(syllabusError(e, 'Could not save')),
    });

    const check = useMutation({
        mutationFn: (outcome: 'READY' | 'NEEDS_SUPPORT') =>
            recordReturnCheck({
                package_session_id: packageSessionId,
                id: query.data?.return_check?.id ?? '',
                outcome,
                note: note.trim() || null,
            }),
        onSuccess: (_d, outcome) => {
            toast.success(
                outcome === 'READY'
                    ? 'Recorded: ready to continue'
                    : 'Recorded: needs support. You can add an extra class from the student’s profile.'
            );
            setNote('');
            refresh();
        },
        onError: (e) => toast.error(syllabusError(e, 'Could not record the return check')),
    });

    if (query.isLoading) {
        return (
            <div className="space-y-2" aria-busy="true">
                <Skeleton className="h-6 w-40" />
                <Skeleton className="h-24 w-full" />
            </div>
        );
    }
    if (query.isError || !query.data) {
        const message = syllabusError(query.error, 'Could not load this student’s syllabus');
        if (quietIfUnplanned && UNPLANNED.test(message)) {
            return <p className="text-caption text-neutral-500">{message}</p>;
        }
        return (
            <div className="space-y-2 rounded-md border border-danger-200 bg-danger-50 p-3 text-body text-danger-700">
                <p>{message}</p>
                <MyButton buttonType="secondary" scale="small" onClick={() => query.refetch()}>
                    Try again
                </MyButton>
            </div>
        );
    }

    const d = query.data;
    const slotUnit = d.slot_unit;
    const count = d.catch_up.reduce((n, g) => n + g.portions.length, 0);
    const toggle = (id: string) =>
        setPicked((prev) => {
            const next = new Set(prev);
            if (next.has(id)) next.delete(id);
            else next.add(id);
            return next;
        });

    return (
        <div className="space-y-4">
            {showBatch && (
                <h3 className="text-subtitle font-semibold text-neutral-800">
                    {[d.batch.course_name, d.batch.level_name, d.batch.batch_name].filter(Boolean).join(' · ')}
                </h3>
            )}
            <div className="flex flex-wrap items-center gap-2">
                <StudentStatusChip row={d} slotUnit={slotUnit} />
                <span className="text-caption text-neutral-500">
                    {d.covered} of {d.total} portions covered
                    {d.joined_on ? ` · joined ${fmtDate(d.joined_on)}` : ''}
                </span>
            </div>

            {d.return_check && (
                <div className="space-y-2 rounded-md border border-warning-300 bg-warning-50 p-3">
                    <p className="text-subtitle font-semibold text-warning-700">
                        Back from a break on {fmtDate(d.return_check.opened_on)}: how are they doing?
                    </p>
                    <Textarea
                        value={note}
                        onChange={(e) => setNote(e.target.value)}
                        placeholder="Note (optional)"
                        rows={2}
                        aria-label="Return check note"
                    />
                    <div className="flex flex-wrap gap-2">
                        <MyButton
                            buttonType="primary"
                            scale="small"
                            disable={check.isPending}
                            onClick={() => check.mutate('READY')}
                        >
                            Ready
                        </MyButton>
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            disable={check.isPending}
                            onClick={() => check.mutate('NEEDS_SUPPORT')}
                        >
                            Needs support
                        </MyButton>
                    </div>
                </div>
            )}

            <div className="space-y-2">
                <div className="flex items-center justify-between gap-2">
                    <h4 className="text-subtitle font-semibold text-neutral-800">
                        Catch-up {count > 0 ? `(${count})` : ''}
                    </h4>
                    {picked.size > 0 && (
                        <MyButton buttonType="primary" scale="small" disable={tick.isPending} onClick={() => tick.mutate()}>
                            {tick.isPending ? 'Saving…' : `Mark ${picked.size} learnt`}
                        </MyButton>
                    )}
                </div>
                {count === 0 ? (
                    <p className="rounded-md border border-dashed border-neutral-300 p-4 text-body text-neutral-500">
                        Nothing to catch up: every portion due so far is covered.
                    </p>
                ) : (
                    <div className="space-y-3">
                        {d.catch_up.map((g) => (
                            <section key={g.unit_id} className="space-y-1">
                                <p className="text-caption font-semibold text-neutral-600">{g.unit}</p>
                                <ul className="divide-y divide-neutral-100 rounded-md border border-neutral-200">
                                    {g.portions.map((p) => (
                                        <li key={p.id}>
                                            <label className="flex cursor-pointer items-start gap-3 p-2 hover:bg-neutral-50">
                                                <Checkbox
                                                    checked={picked.has(p.id)}
                                                    onCheckedChange={() => toggle(p.id)}
                                                    className="mt-0.5"
                                                />
                                                <span className="flex-1">
                                                    <span className="block text-body text-neutral-800">{p.text}</span>
                                                    <span className="block text-caption text-neutral-500">
                                                        {p.due ? `Due ${fmtDate(p.due, true)}` : ''}
                                                        {p.taught_to_batch ? '' : ' · not yet taught to the batch'}
                                                    </span>
                                                </span>
                                            </label>
                                        </li>
                                    ))}
                                </ul>
                            </section>
                        ))}
                    </div>
                )}
            </div>
        </div>
    );
}

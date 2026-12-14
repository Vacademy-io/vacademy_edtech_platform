import { useMemo, useState } from 'react';
import { toast } from 'sonner';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { NotePencil } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { StatusChip, type StatusType } from '@/components/design-system/status-chips';
import { Textarea } from '@/components/ui/textarea';
import { Label } from '@/components/ui/label';
import { cn } from '@/lib/utils';
import {
    deleteLessonNote,
    fetchLessonNotes,
    reviewLessonNote,
    saveLessonNote,
    syllabusError,
    syllabusKeys,
    type LessonNote,
    type LessonNoteStatus,
    type PlanUnit,
} from '@/services/syllabus-tracking';
import { fmtRange } from './format';

export const NOTE_LABEL: Record<LessonNoteStatus, string> = {
    DRAFT: 'Draft',
    SUBMITTED: 'Waiting for approval',
    APPROVED: 'Approved',
    CHANGES_REQUESTED: 'Changes asked',
};
export const NOTE_TONE: Record<LessonNoteStatus, StatusType> = {
    DRAFT: 'INFO',
    SUBMITTED: 'WARNING',
    APPROVED: 'SUCCESS',
    CHANGES_REQUESTED: 'DANGER',
};

/** The batch's planned units with their lesson notes (setting lesson_notes). */
export function LessonNotesView({
    packageSessionId,
    units,
    currentUserId,
}: {
    packageSessionId: string;
    units: PlanUnit[];
    currentUserId: string | null;
}) {
    const q = useQuery({
        queryKey: syllabusKeys.lessonNotes(packageSessionId),
        queryFn: () => fetchLessonNotes(packageSessionId),
    });
    const [open, setOpen] = useState<PlanUnit | null>(null);
    const byUnit = useMemo(() => new Map((q.data?.notes ?? []).map((n) => [n.unit_id, n])), [q.data]);

    if (q.isLoading) return <div className="h-32 animate-pulse rounded-md bg-neutral-100" aria-busy="true" />;
    if (q.isError || !q.data) {
        return (
            <div className="flex flex-col items-start gap-2 rounded-md border border-danger-200 bg-danger-50 p-6">
                <p className="text-subtitle font-semibold text-danger-700">The lesson notes could not be loaded</p>
                <p className="text-body text-danger-700">{syllabusError(q.error, 'Please try again.')}</p>
                <MyButton buttonType="secondary" scale="small" onClick={() => q.refetch()}>
                    Try again
                </MyButton>
            </div>
        );
    }
    const waiting = q.data.notes.filter((n) => n.status === 'SUBMITTED').length;

    return (
        <div className="space-y-2">
            <p className="text-caption text-neutral-500">
                {q.data.approval
                    ? 'Write the plan for a unit and submit it. An admin or the head of department approves it.'
                    : 'Write the plan for a unit. Notes are shared with everyone who teaches this batch.'}
                {q.data.can_review && waiting > 0 && ` ${waiting} waiting for your approval.`}
            </p>
            <ul className="divide-y divide-neutral-100 rounded-md border border-neutral-200">
                {units.map((u) => {
                    const note = byUnit.get(u.id);
                    return (
                        <li key={u.id}>
                            <button
                                type="button"
                                onClick={() => setOpen(u)}
                                className="flex w-full flex-col gap-1 p-3 text-left hover:bg-neutral-50 sm:flex-row sm:items-center sm:justify-between"
                            >
                                <span className={cn('min-w-0', u.depth === 2 && 'pl-4', u.depth === 3 && 'pl-8')}>
                                    <span
                                        className={cn(
                                            'block truncate text-body text-neutral-800',
                                            u.depth === 1 && 'font-semibold'
                                        )}
                                    >
                                        {u.title}
                                    </span>
                                    <span className="text-caption text-neutral-500">{fmtRange(u.start, u.end)}</span>
                                </span>
                                {note ? (
                                    <StatusChip
                                        text={NOTE_LABEL[note.status]}
                                        textSize="text-caption"
                                        status={NOTE_TONE[note.status]}
                                    />
                                ) : (
                                    <span className="flex items-center gap-1 text-caption text-primary-500">
                                        <NotePencil className="size-4" /> Add note
                                    </span>
                                )}
                            </button>
                        </li>
                    );
                })}
            </ul>
            {open && (
                <LessonNoteDialog
                    packageSessionId={packageSessionId}
                    unit={open}
                    note={byUnit.get(open.id) ?? null}
                    approval={q.data.approval}
                    canReview={q.data.can_review}
                    currentUserId={currentUserId}
                    onClose={() => setOpen(null)}
                />
            )}
        </div>
    );
}

function LessonNoteDialog({
    packageSessionId,
    unit,
    note,
    approval,
    canReview,
    currentUserId,
    onClose,
}: {
    packageSessionId: string;
    unit: PlanUnit;
    note: LessonNote | null;
    approval: boolean;
    canReview: boolean;
    currentUserId: string | null;
    onClose: () => void;
}) {
    const queryClient = useQueryClient();
    const [text, setText] = useState(note?.body ?? '');
    const [comment, setComment] = useState('');
    const [asking, setAsking] = useState(false);
    const refresh = () => {
        queryClient.invalidateQueries({ queryKey: syllabusKeys.lessonNotes(packageSessionId) });
        queryClient.invalidateQueries({ queryKey: ['syllabus-tracking', 'lesson-notes-to-review'] });
    };

    const save = useMutation({
        mutationFn: (submit: boolean) =>
            saveLessonNote({ package_session_id: packageSessionId, unit_id: unit.id, body: text, submit }),
        onSuccess: (n) => {
            refresh();
            toast.success(n.status === 'SUBMITTED' ? 'Sent for approval' : 'Lesson note saved');
            onClose();
        },
        onError: (e) => toast.error(syllabusError(e, 'The note could not be saved')),
    });
    const review = useMutation({
        mutationFn: (approve: boolean) =>
            reviewLessonNote({
                package_session_id: packageSessionId,
                unit_id: unit.id,
                approve,
                comment: approve ? undefined : comment,
            }),
        onSuccess: (n) => {
            refresh();
            toast.success(n.status === 'APPROVED' ? 'Lesson note approved' : 'Changes asked');
            onClose();
        },
        onError: (e) => toast.error(syllabusError(e, 'The review could not be saved')),
    });
    const remove = useMutation({
        mutationFn: () => deleteLessonNote(packageSessionId, unit.id),
        onSuccess: () => {
            refresh();
            toast.success('Lesson note deleted');
            onClose();
        },
        onError: (e) => toast.error(syllabusError(e, 'The note could not be deleted')),
    });

    const busy = save.isPending || review.isPending || remove.isPending;
    const reviewing = canReview && note?.status === 'SUBMITTED';
    const changed = text.trim() !== (note?.body ?? '').trim();
    const mine = !note || note.author_user_id === currentUserId;

    const footer = reviewing && !changed ? (
        <div className="flex w-full flex-wrap justify-end gap-2">
            {asking ? (
                <>
                    <MyButton buttonType="secondary" scale="medium" onClick={() => setAsking(false)} disable={busy}>
                        Back
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={busy || !comment.trim()}
                        onClick={() => review.mutate(false)}
                    >
                        Send to the teacher
                    </MyButton>
                </>
            ) : (
                <>
                    <MyButton buttonType="secondary" scale="medium" onClick={() => setAsking(true)} disable={busy}>
                        Ask for changes
                    </MyButton>
                    <MyButton buttonType="primary" scale="medium" onClick={() => review.mutate(true)} disable={busy}>
                        Approve
                    </MyButton>
                </>
            )}
        </div>
    ) : (
        <div className="flex w-full flex-wrap items-center justify-between gap-2">
            <div>
                {note && (mine || canReview) && (
                    <MyButton
                        buttonType="text"
                        scale="medium"
                        disable={busy}
                        onClick={() => window.confirm('Delete this lesson note?') && remove.mutate()}
                    >
                        Delete
                    </MyButton>
                )}
            </div>
            <div className="flex flex-wrap gap-2">
                {approval ? (
                    <>
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            disable={busy || !text.trim()}
                            onClick={() => save.mutate(false)}
                        >
                            Save draft
                        </MyButton>
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            disable={busy || !text.trim() || (note?.status === 'SUBMITTED' && !changed)}
                            onClick={() => save.mutate(true)}
                        >
                            Submit for approval
                        </MyButton>
                    </>
                ) : (
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={busy || !text.trim() || !changed}
                        onClick={() => save.mutate(false)}
                    >
                        Save
                    </MyButton>
                )}
            </div>
        </div>
    );

    return (
        <MyDialog
            heading={`Lesson note: ${unit.title}`}
            open
            onOpenChange={(o) => !o && !busy && onClose()}
            dialogWidth="max-w-2xl"
            footer={footer}
        >
            <div className="space-y-3">
                <div className="flex flex-wrap items-center gap-2 text-caption text-neutral-500">
                    <span>Planned {fmtRange(unit.start, unit.end)}</span>
                    {note && (
                        <StatusChip
                            text={NOTE_LABEL[note.status]}
                            textSize="text-caption"
                            status={NOTE_TONE[note.status]}
                        />
                    )}
                    {note?.author_name && <span>· by {note.author_name}</span>}
                </div>
                {note?.status === 'CHANGES_REQUESTED' && note.review_comment && (
                    <div className="rounded-md border border-danger-200 bg-danger-50 p-3">
                        <p className="text-caption font-semibold text-danger-700">
                            {note.reviewer_name ?? 'The reviewer'} asked for changes
                        </p>
                        <p className="whitespace-pre-wrap text-body text-danger-700">{note.review_comment}</p>
                    </div>
                )}
                {note?.status === 'APPROVED' && note.reviewer_name && (
                    <p className="text-caption text-success-700">Approved by {note.reviewer_name}</p>
                )}
                <div className="space-y-1">
                    <Label htmlFor="lesson-note-body">Plan for this unit</Label>
                    <Textarea
                        id="lesson-note-body"
                        value={text}
                        onChange={(e) => setText(e.target.value)}
                        rows={10}
                        maxLength={20000}
                        placeholder="Objectives, activities, materials, homework…"
                    />
                    {approval && note?.status === 'APPROVED' && changed && (
                        <p className="text-caption text-warning-700">
                            Changing an approved note sends it for approval again.
                        </p>
                    )}
                </div>
                {reviewing && asking && (
                    <div className="space-y-1">
                        <Label htmlFor="lesson-note-comment">What should change?</Label>
                        <Textarea
                            id="lesson-note-comment"
                            value={comment}
                            onChange={(e) => setComment(e.target.value)}
                            rows={4}
                        />
                    </div>
                )}
            </div>
        </MyDialog>
    );
}

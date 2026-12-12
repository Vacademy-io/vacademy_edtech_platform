import { useEffect, useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogFooter,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { Textarea } from '@/components/ui/textarea';
import { Checkbox } from '@/components/ui/checkbox';
import { MyButton } from '@/components/design-system/button';
import {
    fetchFeedbackStudents,
    pendingFeedbackKey,
    skipClassFeedback,
    submitClassFeedback,
    type FeedbackEntry,
    type PendingFeedbackClass,
} from '@/services/live-class-feedback';

interface PerStudent {
    feedback: string;
    improvement: string;
}

const ATTENDANCE_LABEL: Record<string, string> = {
    PRESENT: 'Present',
    BELOW_RULE: 'Left early',
    NOT_JOINED: 'Did not join',
};

/**
 * Opens when a class with the tutor-feedback switch on has ended. The tutor writes a remark
 * per learner (plus topics covered and homework shared by all); each one is saved as a
 * "Live class feedback" remark on the learner, which the learner and parent can read when the
 * tutor leaves the checkbox on.
 */
export function ClassFeedbackDialog({
    instituteId,
    cls,
    onLater,
}: {
    instituteId: string;
    cls: PendingFeedbackClass;
    /** Close without saving; the class is asked about again after a reload. */
    onLater: () => void;
}) {
    const queryClient = useQueryClient();
    const [values, setValues] = useState<Record<string, PerStudent>>({});
    const [topics, setTopics] = useState('');
    const [homework, setHomework] = useState('');
    const [visible, setVisible] = useState(true);

    const studentsQuery = useQuery({
        queryKey: ['live-class-feedback-students', instituteId, cls.schedule_id],
        queryFn: () => fetchFeedbackStudents(instituteId, cls.schedule_id),
        staleTime: 60_000,
    });
    const students = useMemo(() => studentsQuery.data ?? [], [studentsQuery.data]);

    useEffect(() => {
        setValues({});
        setTopics('');
        setHomework('');
    }, [cls.schedule_id]);

    const refreshPending = () =>
        queryClient.invalidateQueries({ queryKey: pendingFeedbackKey(instituteId) });

    const save = useMutation({
        mutationFn: () => {
            const entries: FeedbackEntry[] = students.map((s) => {
                const v = values[s.user_id];
                return {
                    student_user_id: s.user_id,
                    feedback: v?.feedback?.trim() || undefined,
                    improvement_areas: v?.improvement?.trim() || undefined,
                    topics_covered: topics.trim() || undefined,
                    homework: homework.trim() || undefined,
                    visible_to_learner: visible,
                };
            });
            // A learner with nothing of their own written gets no entry, even when topics are shared.
            const filled = entries.filter((e) => e.feedback || e.improvement_areas);
            return submitClassFeedback(instituteId, cls.schedule_id, filled);
        },
        onSuccess: (res) => {
            toast.success(
                res.saved > 0 ? `Feedback saved for ${res.saved} learner(s)` : 'Nothing to save'
            );
            refreshPending();
        },
        onError: () => toast.error('Could not save the feedback. Please try again.'),
    });

    const skip = useMutation({
        mutationFn: () => skipClassFeedback(instituteId, cls.schedule_id),
        onSuccess: refreshPending,
        onError: () => toast.error('Could not skip this class. Please try again.'),
    });

    const anyText = students.some((s) => {
        const v = values[s.user_id];
        return !!(v?.feedback?.trim() || v?.improvement?.trim());
    });
    const busy = save.isPending || skip.isPending;

    const setField = (userId: string, patch: Partial<PerStudent>) =>
        setValues((prev) => ({
            ...prev,
            [userId]: { feedback: '', improvement: '', ...prev[userId], ...patch },
        }));

    return (
        <Dialog open onOpenChange={(open) => !open && !busy && onLater()}>
            <DialogContent className="flex max-h-screen w-full max-w-2xl flex-col gap-3 overflow-hidden">
                <DialogHeader>
                    <DialogTitle>How did the class go?</DialogTitle>
                    <DialogDescription>
                        {cls.title ?? 'Live class'} · {cls.class_date}
                        {cls.start_time ? ` · ${cls.start_time.slice(0, 5)}` : ''}
                    </DialogDescription>
                </DialogHeader>

                <div className="flex-1 space-y-3 overflow-y-auto pr-1">
                    <div className="grid gap-2 sm:grid-cols-2">
                        <label className="flex flex-col gap-1 text-caption font-medium">
                            Topics covered (all learners)
                            <Textarea
                                value={topics}
                                onChange={(e) => setTopics(e.target.value)}
                                rows={2}
                                placeholder="What was taught in this class"
                                disabled={busy}
                            />
                        </label>
                        <label className="flex flex-col gap-1 text-caption font-medium">
                            Homework / follow-up (all learners)
                            <Textarea
                                value={homework}
                                onChange={(e) => setHomework(e.target.value)}
                                rows={2}
                                placeholder="Optional"
                                disabled={busy}
                            />
                        </label>
                    </div>

                    {studentsQuery.isLoading ? (
                        <div className="h-24 animate-pulse rounded-md bg-muted" />
                    ) : studentsQuery.isError ? (
                        <p className="text-caption text-danger-600">
                            Could not load the learners of this class.
                        </p>
                    ) : students.length === 0 ? (
                        <p className="text-caption text-muted-foreground">
                            No registered learners are linked to this class.
                        </p>
                    ) : (
                        <ul className="flex flex-col gap-3">
                            {students.map((s) => (
                                <li
                                    key={s.user_id}
                                    className="flex flex-col gap-2 rounded-md border border-border p-3"
                                >
                                    <div className="flex items-center justify-between gap-2">
                                        <span className="text-body font-medium">
                                            {s.name || 'Learner'}
                                        </span>
                                        {s.attendance && (
                                            <span className="text-caption text-muted-foreground">
                                                {ATTENDANCE_LABEL[s.attendance] ?? s.attendance}
                                            </span>
                                        )}
                                    </div>
                                    <Textarea
                                        value={values[s.user_id]?.feedback ?? ''}
                                        onChange={(e) =>
                                            setField(s.user_id, { feedback: e.target.value })
                                        }
                                        rows={2}
                                        placeholder="Performance, participation and understanding"
                                        disabled={busy}
                                    />
                                    <Textarea
                                        value={values[s.user_id]?.improvement ?? ''}
                                        onChange={(e) =>
                                            setField(s.user_id, { improvement: e.target.value })
                                        }
                                        rows={1}
                                        placeholder="Areas needing support (optional)"
                                        disabled={busy}
                                    />
                                </li>
                            ))}
                        </ul>
                    )}
                </div>

                <label className="flex items-center gap-2 text-caption">
                    <Checkbox
                        checked={visible}
                        onCheckedChange={(c) => setVisible(c === true)}
                        disabled={busy}
                    />
                    Show this feedback to the learner and their parent
                </label>

                <DialogFooter className="gap-2 sm:justify-between">
                    <div className="flex gap-2">
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={onLater}
                            disable={busy}
                        >
                            Later
                        </MyButton>
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => skip.mutate()}
                            disable={busy}
                        >
                            No feedback for this class
                        </MyButton>
                    </div>
                    <MyButton
                        buttonType="primary"
                        scale="small"
                        onClick={() => save.mutate()}
                        disable={busy || !anyText}
                    >
                        {save.isPending ? 'Saving…' : 'Save feedback'}
                    </MyButton>
                </DialogFooter>
            </DialogContent>
        </Dialog>
    );
}

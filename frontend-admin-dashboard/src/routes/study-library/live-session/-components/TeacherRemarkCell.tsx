import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { NotePencil } from '@phosphor-icons/react';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { Textarea } from '@/components/ui/textarea';
import { Checkbox } from '@/components/ui/checkbox';
import { MyButton } from '@/components/design-system/button';
import {
    scheduleRemarksKey,
    submitClassFeedback,
    type ScheduleRemark,
} from '@/services/live-class-feedback';

/**
 * The attendance sheet's "Teacher remark" cell: add or edit the tutor's remark on one learner for
 * this class. It is saved as a Live class feedback remark, so it also appears in the learner's
 * Overview > Remarks (and, when the checkbox is on, in the learner and parent portals).
 */
export function TeacherRemarkCell({
    instituteId,
    scheduleId,
    studentUserId,
    studentName,
    remark,
}: {
    instituteId: string;
    scheduleId: string;
    studentUserId: string;
    studentName: string;
    remark?: ScheduleRemark;
}) {
    const queryClient = useQueryClient();
    const [open, setOpen] = useState(false);
    const [text, setText] = useState('');
    const [visible, setVisible] = useState(true);

    const save = useMutation({
        // The other fields of an earlier remark (topics, support areas, homework from the
        // after-class dialog) are sent back as they were so editing the text keeps them.
        mutationFn: () =>
            submitClassFeedback(instituteId, scheduleId, [
                {
                    student_user_id: studentUserId,
                    feedback: text.trim(),
                    topics_covered: remark?.topics_covered ?? undefined,
                    improvement_areas: remark?.improvement_areas ?? undefined,
                    homework: remark?.homework ?? undefined,
                    visible_to_learner: visible,
                },
            ]),
        onSuccess: () => {
            toast.success('Remark saved');
            setOpen(false);
            queryClient.invalidateQueries({ queryKey: scheduleRemarksKey(instituteId, scheduleId) });
        },
        onError: () => toast.error('Could not save the remark. Please try again.'),
    });

    const handleOpenChange = (next: boolean) => {
        if (next) {
            setText(remark?.feedback ?? '');
            setVisible(remark?.visible_to_learner ?? true);
        }
        setOpen(next);
    };

    const existing = remark?.feedback?.trim();

    return (
        <Popover open={open} onOpenChange={handleOpenChange}>
            <PopoverTrigger asChild>
                <button
                    type="button"
                    className="flex max-w-48 items-center gap-1 rounded-md px-2 py-1 text-caption text-muted-foreground hover:bg-muted"
                    title={existing || 'Add a remark'}
                >
                    <NotePencil size={14} className="shrink-0" />
                    <span className="truncate">{existing || 'Add remark'}</span>
                </button>
            </PopoverTrigger>
            <PopoverContent align="start" className="flex w-80 flex-col gap-2">
                <p className="text-caption font-medium">Remark for {studentName}</p>
                <Textarea
                    value={text}
                    onChange={(e) => setText(e.target.value)}
                    rows={3}
                    placeholder="Performance, participation, understanding"
                    disabled={save.isPending}
                />
                <label className="flex items-center gap-2 text-caption">
                    <Checkbox
                        checked={visible}
                        onCheckedChange={(c) => setVisible(c === true)}
                        disabled={save.isPending}
                    />
                    Show to the learner and their parent
                </label>
                <div className="flex justify-end">
                    <MyButton
                        buttonType="primary"
                        scale="small"
                        onClick={() => save.mutate()}
                        disable={save.isPending || !text.trim()}
                    >
                        {save.isPending ? 'Saving…' : 'Save remark'}
                    </MyButton>
                </div>
            </PopoverContent>
        </Popover>
    );
}

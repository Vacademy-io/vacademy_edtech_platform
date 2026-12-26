import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { ListChecks } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import { AddEditCriteriaDialog } from '@/routes/assessment/create-assessment/$assessmentId/$examtype/-components/StepComponents/-components/AddEditCriteriaDialog';
import {
    fetchAssignmentAiCriteria,
    saveAssignmentAiCriteria,
    type AssignmentAiCriteria,
    type AssignmentAiCriteriaView,
} from '@/services/study-library/slide-operations/assignment-ai-evaluation';

export const ASSIGNMENT_AI_CRITERIA_KEY = 'ASSIGNMENT_AI_CRITERIA';

const fmt = (n: number) => (Number.isInteger(n) ? String(n) : n.toFixed(1));

const errorText = (error: unknown, fallback: string): string => {
    const data = (error as { response?: { data?: { ex?: string; message?: string } } })?.response
        ?.data;
    return data?.ex || data?.message || fallback;
};

const summaryOf = (view: AssignmentAiCriteriaView | undefined, totalMarks: number): string => {
    if (!view) return '';
    if (!totalMarks) return 'Set Total Marks on this assignment first - the criteria add up to it.';
    const criteria = view.criteria?.criteria ?? [];
    if (criteria.length === 0) {
        return 'Not set - the AI writes its own criteria on the first check.';
    }
    const marks = criteria.reduce((sum, c) => sum + (c.max_marks || 0), 0);
    return `${criteria.length} ${criteria.length === 1 ? 'criterion' : 'criteria'} · ${fmt(marks)} marks - the AI marks every copy by them.`;
};

/**
 * The teacher's marking criteria for the AI check of one assignment, edited with the same
 * dialog assessments use. Without criteria the AI writes its own, as before.
 */
export const AssignmentAiCriteriaPanel = ({
    slideId,
    totalMarks: totalMarksInForm,
    className,
}: {
    slideId: string;
    /** The editor's Total Marks as typed (saved or not); otherwise the assignment's saved marks. */
    totalMarks?: number | null;
    className?: string;
}) => {
    const queryClient = useQueryClient();
    const [open, setOpen] = useState(false);
    const query = useQuery({
        queryKey: [ASSIGNMENT_AI_CRITERIA_KEY, slideId],
        queryFn: () => fetchAssignmentAiCriteria(slideId),
        enabled: Boolean(slideId),
        // Read again whenever it is shown: Total Marks may have just been saved in the editor.
        staleTime: 0,
    });
    const save = useMutation({
        mutationFn: (criteria: AssignmentAiCriteria | null) => saveAssignmentAiCriteria(slideId, criteria),
        onSuccess: (view) => queryClient.setQueryData([ASSIGNMENT_AI_CRITERIA_KEY, slideId], view),
        onError: (error) => toast.error(errorText(error, 'The criteria could not be saved. Try again.')),
    });

    const view = query.data;
    const hasCriteria = (view?.criteria?.criteria?.length ?? 0) > 0;
    const totalMarks = (totalMarksInForm !== undefined ? totalMarksInForm : view?.total_marks) ?? 0;

    return (
        <div className={cn('flex flex-col gap-3 rounded-md border border-neutral-200 p-3', className)}>
            <div className="flex flex-col gap-3 sm:flex-row sm:items-start">
                <div className="flex min-w-0 flex-1 items-start gap-3">
                    <span className="flex size-9 shrink-0 items-center justify-center rounded-md bg-primary-50">
                        <ListChecks size={20} className="text-primary-500" />
                    </span>
                    <div className="flex min-w-0 flex-1 flex-col">
                        <span className="text-body font-medium text-neutral-800">
                            AI marking criteria
                        </span>
                        <span className="text-caption text-neutral-500">
                            {query.isLoading
                                ? 'Loading the criteria...'
                                : query.isError
                                  ? 'The criteria could not be loaded.'
                                  : summaryOf(view, totalMarks)}
                        </span>
                    </div>
                </div>
                <div className="flex flex-col gap-2 sm:flex-row sm:items-center">
                    {hasCriteria && (
                        <MyButton
                            buttonType="text"
                            scale="small"
                            className="h-9 w-full sm:h-6 sm:w-auto"
                            disable={save.isPending}
                            onClick={() =>
                                save.mutate(null, {
                                    onSuccess: () =>
                                        toast.success('The AI will write its own criteria again.'),
                                })
                            }
                        >
                            Use AI&apos;s own
                        </MyButton>
                    )}
                    <MyButton
                        buttonType="secondary"
                        scale="small"
                        className="h-9 w-full sm:h-6 sm:w-auto"
                        disable={!view || !totalMarks || save.isPending}
                        onClick={() => setOpen(true)}
                    >
                        {hasCriteria ? 'Edit criteria' : 'Set criteria'}
                    </MyButton>
                </div>
            </div>
            {open && view && totalMarks > 0 && (
                <AddEditCriteriaDialog
                    open={open}
                    question={{
                        id: slideId,
                        text: view.assignment_text || '',
                        question_type: 'LONG_ANSWER',
                        max_marks: totalMarks,
                    }}
                    existingCriteria={view.criteria ?? undefined}
                    onSave={(criteria) => save.mutateAsync(criteria)}
                    onClose={() => setOpen(false)}
                />
            )}
        </div>
    );
};

export default AssignmentAiCriteriaPanel;

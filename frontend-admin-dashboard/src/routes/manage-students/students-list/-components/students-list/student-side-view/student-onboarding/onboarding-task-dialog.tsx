/** A staff task for one person: tick the list, leave a note, finish. */
import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import {
    completeStepInstance,
    saveStepInstanceProgress,
} from '@/routes/audience-manager/onboarding/-services/onboarding-service';
import { serverMessage } from '@/routes/audience-manager/onboarding/-services/step-types';
import {
    fetchOnboardingTask,
    onboardingTaskKey,
} from '@/routes/audience-manager/onboarding/-services/step-work-types';
import { StepDialogShell, type StepDialogProps } from './onboarding-step-dialog-parts';

export function OnboardingTaskDialog({
    stepInstanceId,
    stepName,
    onClose,
    onChanged,
}: StepDialogProps) {
    const { t } = useTranslation('audienceManagerOnboardingStepTypes');
    const queryClient = useQueryClient();
    const { data: task, ...query } = useQuery({
        queryKey: onboardingTaskKey(stepInstanceId),
        queryFn: () => fetchOnboardingTask(stepInstanceId),
        refetchOnWindowFocus: false,
    });
    const [done, setDone] = useState<string[]>([]);
    const [note, setNote] = useState('');
    useEffect(() => {
        if (!task) return;
        setDone(task.checklist.filter((item) => item.done).map((item) => item.key));
        setNote(task.note ?? '');
    }, [task]);

    const save = useMutation({
        mutationFn: (finish: boolean) =>
            (finish ? completeStepInstance : saveStepInstanceProgress)(stepInstanceId, {
                done,
                note: note.trim(),
            }),
        onSuccess: (_, finish) => {
            toast.success(t(finish ? 'staffTask.finished' : 'common.saved'));
            queryClient.invalidateQueries({ queryKey: onboardingTaskKey(stepInstanceId) });
            onChanged();
            if (finish) onClose();
        },
        onError: (error) => toast.error(serverMessage(error, t('common.failed'))),
    });

    const open = task?.status === 'IN_PROGRESS' && task.can_edit;
    const left = (task?.checklist ?? []).filter((item) => !done.includes(item.key)).length;

    return (
        <StepDialogShell heading={stepName} onClose={onClose} query={query} loaded={!!task}>
            {task?.instructions && (
                <p className="whitespace-pre-line text-body text-neutral-700">
                    {task.instructions}
                </p>
            )}
            {(task?.checklist.length ?? 0) > 0 && (
                <ul className="flex flex-col gap-1 rounded-lg border border-neutral-200 p-2">
                    {task!.checklist.map((item) => (
                        <li key={item.key} className="flex items-center gap-3 p-2">
                            <Checkbox
                                aria-label={item.label}
                                id={`task-${item.key}`}
                                checked={done.includes(item.key)}
                                disabled={!open}
                                onCheckedChange={(checked) =>
                                    setDone((keys) =>
                                        checked
                                            ? [...keys, item.key]
                                            : keys.filter((k) => k !== item.key)
                                    )
                                }
                            />
                            <Label
                                htmlFor={`task-${item.key}`}
                                className="cursor-pointer text-body"
                            >
                                {item.label}
                            </Label>
                        </li>
                    ))}
                </ul>
            )}
            {open ? (
                <div className="flex flex-col gap-1.5">
                    <Label htmlFor="task-done-note">{t('common.staffNote')}</Label>
                    <Textarea
                        id="task-done-note"
                        value={note}
                        onChange={(e) => setNote(e.target.value)}
                        rows={2}
                        maxLength={2000}
                    />
                </div>
            ) : (
                task?.note && (
                    <p className="whitespace-pre-line text-body text-neutral-600">{task.note}</p>
                )
            )}
            {open && (
                <div className="flex justify-end gap-2">
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        disable={save.isPending}
                        onClick={() => save.mutate(false)}
                    >
                        {t('common.save')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={save.isPending || left > 0}
                        onClick={() => save.mutate(true)}
                    >
                        {left > 0 ? t('staffTask.left', { count: left }) : t('staffTask.finish')}
                    </MyButton>
                </div>
            )}
        </StepDialogShell>
    );
}

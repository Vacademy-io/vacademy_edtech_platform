import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { ListChecks, WarningCircle } from '@phosphor-icons/react';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { Card, CardContent } from '@/components/ui/card';
import {
    CHOICE_GROUPS_QUERY_KEY,
    choiceGroupsQuery,
    saveChoiceGroups,
    type ChoiceGroup,
} from '@/services/assessment-choice-groups';
import { getQuestionDataForSection } from '@/routes/assessment/create-assessment/$assessmentId/$examtype/-services/assessment-services';
import { AttemptAnyNDialog } from './AttemptAnyNDialog';
import { describeChoice, toChoiceQuestions } from './choice-utils';

interface Props {
    assessmentId: string;
    sections: Array<{ id: string; name: string }>;
}

/** "Attempt any N" for a saved test that a teacher or the AI marks. */
export const AttemptAnyNCard = ({ assessmentId, sections }: Props) => {
    const { t } = useTranslation('assessmentAttemptAnyN');
    const queryClient = useQueryClient();
    const [open, setOpen] = useState(false);
    const [releasedAffected, setReleasedAffected] = useState(0);

    const view = useQuery(choiceGroupsQuery(assessmentId));
    const groups = view.data?.choice_groups ?? [];
    const available = !!view.data && (view.data.supported !== false || groups.length > 0);
    const questionsData = useQuery({
        ...getQuestionDataForSection({
            assessmentId,
            sectionIds: sections.map((s) => s.id).join(','),
        }),
        enabled: available && sections.length > 0,
    });
    const questions = toChoiceQuestions(sections, questionsData.data ?? {});

    const save = useMutation({
        mutationFn: (next: ChoiceGroup[]) => saveChoiceGroups(assessmentId, next),
        onSuccess: async (result) => {
            setOpen(false);
            setReleasedAffected(result.released_results_affected ?? 0);
            toast.success(
                t('toast.saved', { paper: result.paper_max, updated: result.results_updated })
            );
            await Promise.all([
                queryClient.invalidateQueries({
                    queryKey: [CHOICE_GROUPS_QUERY_KEY, assessmentId],
                }),
                queryClient.invalidateQueries({
                    queryKey: ['GET_ASSESSMENT_DETAILS', assessmentId],
                }),
            ]);
        },
        onError: (error: { response?: { data?: { ex?: string } } }) => {
            toast.error(error?.response?.data?.ex || t('toast.failed'));
        },
    });

    // Nothing to offer on auto-scored tests, or where the setting cannot be read.
    if (!available) return null;

    return (
        <Card className="mb-3 border-neutral-200 shadow-sm">
            <CardContent className="flex flex-col gap-3 p-4">
                <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                    <div className="flex min-w-0 items-start gap-3">
                        <div className="flex size-9 shrink-0 items-center justify-center rounded-lg bg-primary-50 text-primary-500">
                            <ListChecks size={18} />
                        </div>
                        <div className="min-w-0">
                            <h3 className="text-subtitle font-semibold text-neutral-700">
                                {t('title')}
                            </h3>
                            <p className="text-caption text-neutral-500">{t('subtitle')}</p>
                        </div>
                    </div>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        className="shrink-0 self-start sm:self-auto"
                        onClick={() => setOpen(true)}
                        disable={questions.length < 2}
                    >
                        {groups.length > 0 ? t('edit') : t('setUp')}
                    </MyButton>
                </div>

                {groups.length > 0 && questions.length > 0 && (
                    <div className="flex flex-col gap-1 border-t border-neutral-100 pt-3">
                        {groups.map((group, index) => (
                            <p key={group.id ?? index} className="text-body text-neutral-700">
                                <span className="font-semibold">
                                    {t('summary', {
                                        attempt: group.attempt,
                                        questions: describeChoice(
                                            group.question_ids,
                                            group.units,
                                            questions
                                        ),
                                    })}
                                </span>
                                <span className="text-neutral-500">
                                    {' · '}
                                    {t(`policy.${group.policy}`)}
                                </span>
                            </p>
                        ))}
                        <p className="text-caption text-neutral-500">
                            {t('total', {
                                paper: view.data?.paper_max,
                                all: view.data?.total_marks,
                            })}
                        </p>
                    </div>
                )}

                {releasedAffected > 0 && (
                    <p className="flex items-start gap-2 rounded-md bg-warning-50 p-3 text-body text-neutral-700">
                        <WarningCircle className="mt-1 shrink-0 text-warning-600" />
                        {t('releasedAffected', { count: releasedAffected })}
                    </p>
                )}
            </CardContent>

            {open && (
                <AttemptAnyNDialog
                    questions={questions}
                    saved={groups}
                    isSaving={save.isPending}
                    onClose={() => setOpen(false)}
                    onSave={(next) => save.mutate(next)}
                />
            )}
        </Card>
    );
};

import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { serverMessage } from '@/routes/audience-manager/onboarding/-services/step-types';
import { ElectiveChoiceFields } from './elective-choice-fields';
import {
    electivesOf,
    learnerElectivesKey,
    saveLearnerElectives,
    unfinishedGroup,
    useLearnerElectives,
    type LearnerElectives,
} from './electives';

/** A student's electives in each batch that has any, with a way to change them. Hidden otherwise. */
export function ElectivesCard({ instituteId, userId }: { instituteId: string; userId: string }) {
    const { t } = useTranslation('electives');
    const { data } = useLearnerElectives(instituteId, userId);
    if (!data || data.length === 0) return null;
    return (
        <div className="rounded-lg border border-neutral-200 bg-white">
            <p className="border-b border-neutral-100 px-3 py-2 text-caption font-medium text-neutral-700">
                {t('card.title')}
            </p>
            <ul className="divide-y divide-neutral-100">
                {data.map((batch) => (
                    <BatchRow key={batch.batch_id} batch={batch} userId={userId} />
                ))}
            </ul>
        </div>
    );
}

function BatchRow({ batch, userId }: { batch: LearnerElectives; userId: string }) {
    const { t } = useTranslation('electives');
    const queryClient = useQueryClient();
    const [draft, setDraft] = useState<string[] | null>(null);
    const name = new Map(batch.subjects.map((subject) => [subject.id, subject.name]));
    const chosen = electivesOf(batch.groups, batch.chosen);
    const unfinished = draft ? unfinishedGroup(batch.groups, draft) : null;

    const save = useMutation({
        mutationFn: () =>
            saveLearnerElectives({
                batch_id: batch.batch_id,
                user_id: userId,
                subject_ids: draft ?? [],
            }),
        onSuccess: () => {
            toast.success(t('card.saved'));
            setDraft(null);
            void queryClient.invalidateQueries({ queryKey: learnerElectivesKey(userId) });
            void queryClient.invalidateQueries({
                queryKey: ['electives', 'batch', batch.batch_id],
            });
        },
        onError: (error) => toast.error(serverMessage(error, t('failed'))),
    });

    return (
        <li className="flex flex-col gap-2 px-3 py-2.5">
            <div className="flex flex-wrap items-start justify-between gap-2">
                <div className="min-w-0">
                    <p className="text-caption text-neutral-500">{batch.batch_name}</p>
                    <p className="text-body text-neutral-900">
                        {chosen.length > 0
                            ? chosen.map((id) => name.get(id) ?? t('removedSubject')).join(', ')
                            : t('card.notChosen')}
                    </p>
                </div>
                {!draft && (
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        onClick={() => setDraft(chosen)}
                    >
                        {t(chosen.length > 0 ? 'card.change' : 'card.choose')}
                    </MyButton>
                )}
            </div>
            {draft && (
                <div className="flex flex-col gap-3 rounded-lg bg-neutral-50 p-3">
                    <ElectiveChoiceFields
                        groups={batch.groups}
                        subjects={batch.subjects}
                        chosen={draft}
                        onChange={setDraft}
                        idPrefix={`card-${batch.batch_id}`}
                    />
                    {unfinished && (
                        <p className="text-caption text-warning-700">
                            {t('chooseExactly', {
                                name: unfinished.name,
                                count: unfinished.choose_count,
                            })}
                        </p>
                    )}
                    <div className="flex justify-end gap-2">
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            disable={save.isPending}
                            onClick={() => setDraft(null)}
                        >
                            {t('cancel')}
                        </MyButton>
                        <MyButton
                            type="button"
                            buttonType="primary"
                            scale="small"
                            disable={!!unfinished || save.isPending}
                            onClick={() => save.mutate()}
                        >
                            {t('save')}
                        </MyButton>
                    </div>
                </div>
            )}
        </li>
    );
}

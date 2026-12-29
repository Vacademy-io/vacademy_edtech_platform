import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Plus, Trash } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import { Checkbox } from '@/components/ui/checkbox';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import type { ChoiceGroup, ChoicePolicy } from '@/services/assessment-choice-groups';
import { cn } from '@/lib/utils';
import {
    choiceCount,
    draftError,
    paperTotals,
    toDrafts,
    toGroups,
    type ChoiceDraft,
    type ChoiceQuestion,
} from './choice-utils';

let draftCounter = 0;
const newDraft = (): ChoiceDraft => ({
    key: `new-${++draftCounter}`,
    questionIds: [],
    attempt: '',
    policy: 'best',
});

interface Props {
    questions: ChoiceQuestion[];
    saved: ChoiceGroup[];
    isSaving: boolean;
    onClose: () => void;
    onSave: (groups: ChoiceGroup[]) => void;
}

/** Mounted only while open, so it always starts from what is saved. */
export const AttemptAnyNDialog = ({ questions, saved, isSaving, onClose, onSave }: Props) => {
    const { t } = useTranslation('assessmentAttemptAnyN');
    const [drafts, setDrafts] = useState<ChoiceDraft[]>(() =>
        saved.length > 0 ? toDrafts(saved, questions) : [newDraft()]
    );
    const [showErrors, setShowErrors] = useState(false);
    const totals = paperTotals(questions, drafts);

    const update = (key: string, patch: Partial<ChoiceDraft>) =>
        setDrafts((all) => all.map((d) => (d.key === key ? { ...d, ...patch } : d)));

    const submit = () => {
        if (drafts.some(draftError)) {
            setShowErrors(true);
            return;
        }
        onSave(toGroups(drafts));
    };

    return (
        <MyDialog
            open
            onOpenChange={(open) => !open && !isSaving && onClose()}
            heading={t('title')}
            footerLeft={
                <p className="text-body font-semibold text-neutral-700">
                    {t('dialog.total', { paper: totals.paper, all: totals.all })}
                </p>
            }
            footer={
                <>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        onClick={onClose}
                        disable={isSaving}
                    >
                        {t('dialog.cancel')}
                    </MyButton>
                    <MyButton type="button" onClick={submit} disable={isSaving}>
                        {isSaving ? t('dialog.saving') : t('dialog.save')}
                    </MyButton>
                </>
            }
        >
            <div className="flex flex-col gap-4">
                <p className="text-body text-neutral-600">{t('dialog.intro')}</p>

                {drafts.length === 0 && (
                    <p className="rounded-md border border-dashed border-neutral-300 p-4 text-body text-neutral-500">
                        {t('dialog.empty')}
                    </p>
                )}

                {drafts.map((draft, index) => {
                    // A question can be in only one choice.
                    const taken = new Set(
                        drafts.filter((d) => d.key !== draft.key).flatMap((d) => d.questionIds)
                    );
                    const error = showErrors ? draftError(draft) : null;
                    return (
                        <div
                            key={draft.key}
                            className={cn(
                                'flex flex-col gap-3 rounded-lg border p-4',
                                error ? 'border-danger-600' : 'border-neutral-200'
                            )}
                        >
                            <div className="flex items-center justify-between gap-2">
                                <h4 className="text-subtitle font-semibold text-neutral-700">
                                    {t('dialog.group', { number: index + 1 })}
                                </h4>
                                <MyButton
                                    type="button"
                                    buttonType="text"
                                    scale="small"
                                    onClick={() =>
                                        setDrafts((all) => all.filter((d) => d.key !== draft.key))
                                    }
                                >
                                    <Trash /> {t('dialog.remove')}
                                </MyButton>
                            </div>

                            <p className="text-caption text-neutral-500">{t('dialog.pick')}</p>
                            <div className="flex max-h-60 flex-col gap-1 overflow-y-auto">
                                {questions.map((q, i) => (
                                    <div key={q.id} className="flex flex-col gap-1">
                                        {q.sectionId !== questions[i - 1]?.sectionId && (
                                            <p className="pt-1 text-caption font-semibold text-neutral-600">
                                                {q.sectionName}
                                            </p>
                                        )}
                                        <label
                                            className={cn(
                                                'flex cursor-pointer items-start gap-3 rounded-md border border-neutral-200 p-2',
                                                taken.has(q.id) && 'cursor-not-allowed opacity-50'
                                            )}
                                        >
                                            <Checkbox
                                                className="mt-1"
                                                disabled={taken.has(q.id)}
                                                checked={draft.questionIds.includes(q.id)}
                                                onCheckedChange={(checked) =>
                                                    update(draft.key, {
                                                        questionIds:
                                                            checked === true
                                                                ? [...draft.questionIds, q.id]
                                                                : draft.questionIds.filter(
                                                                      (id) => id !== q.id
                                                                  ),
                                                    })
                                                }
                                            />
                                            <span className="shrink-0 text-body font-semibold text-neutral-700">
                                                Q{q.number}
                                            </span>
                                            <span className="min-w-0 flex-1 truncate text-body text-neutral-600">
                                                {q.preview}
                                            </span>
                                            <span className="shrink-0 text-caption text-neutral-500">
                                                {t('dialog.marks', { marks: q.marks })}
                                            </span>
                                        </label>
                                    </div>
                                ))}
                            </div>

                            <MyInput
                                inputType="number"
                                label={t('dialog.attempt')}
                                inputPlaceholder="2"
                                input={draft.attempt}
                                min={1}
                                onChangeFunction={(e) =>
                                    update(draft.key, { attempt: e.target.value })
                                }
                            />

                            <p className="text-caption text-neutral-500">{t('dialog.policy')}</p>
                            <RadioGroup
                                value={draft.policy}
                                onValueChange={(value) =>
                                    update(draft.key, { policy: value as ChoicePolicy })
                                }
                                className="flex flex-col gap-2"
                            >
                                {(['best', 'first'] as const).map((policy) => (
                                    <label
                                        key={policy}
                                        className="flex cursor-pointer items-center gap-2 text-body text-neutral-700"
                                    >
                                        <RadioGroupItem value={policy} />
                                        {t(`policy.${policy}`)}
                                    </label>
                                ))}
                            </RadioGroup>

                            {error && (
                                <p className="text-body text-danger-600">
                                    {t(`errors.${error}`, {
                                        max: Math.max(choiceCount(draft) - 1, 1),
                                    })}
                                </p>
                            )}
                        </div>
                    );
                })}

                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="small"
                    className="self-start"
                    onClick={() => setDrafts((all) => [...all, newDraft()])}
                >
                    <Plus /> {t('dialog.add')}
                </MyButton>

                <p className="text-caption text-neutral-500">{t('dialog.note')}</p>
            </div>
        </MyDialog>
    );
};

import { ArrowDown, ArrowUp, Plus, Trash, X } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';
import { MAX_OPTIONS, type DraftQuestion } from '../../-utils/ai-class-quiz';

/** One question of a quiz: its text, its options and which is right. */
export function AiClassQuestionEditor({
    question,
    index,
    count,
    onChange,
    onMove,
    onRemove,
}: {
    question: DraftQuestion;
    index: number;
    count: number;
    onChange: (next: DraftQuestion) => void;
    onMove: (step: -1 | 1) => void;
    onRemove: () => void;
}) {
    const { t } = useAiClassText();
    const number = index + 1;
    const id = `ai-quiz-${index}`;
    const set = (next: Partial<DraftQuestion>) => onChange({ ...question, ...next });

    const removeOption = (at: number) =>
        set({
            options: question.options.filter((_, i) => i !== at),
            correct:
                question.correct === null || question.correct === at
                    ? null
                    : question.correct - (question.correct > at ? 1 : 0),
        });

    return (
        <fieldset className="flex min-w-0 flex-col gap-3 rounded-md border border-neutral-200 p-3">
            <legend className="sr-only">{t('quiz.question', { number })}</legend>
            <div className="flex items-center justify-between gap-2">
                <p className="text-body font-semibold text-neutral-700">
                    {t('quiz.question', { number })}
                </p>
                <span className="flex items-center gap-1">
                    <MyButton
                        type="button"
                        buttonType="text"
                        scale="medium"
                        layoutVariant="icon"
                        disable={index === 0}
                        aria-label={t('quiz.moveUp', { number })}
                        onClick={() => onMove(-1)}
                    >
                        <ArrowUp size={16} />
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="text"
                        scale="medium"
                        layoutVariant="icon"
                        disable={index === count - 1}
                        aria-label={t('quiz.moveDown', { number })}
                        onClick={() => onMove(1)}
                    >
                        <ArrowDown size={16} />
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="text"
                        scale="medium"
                        layoutVariant="icon"
                        aria-label={t('quiz.remove', { number })}
                        onClick={onRemove}
                    >
                        <Trash size={16} />
                    </MyButton>
                </span>
            </div>
            <div className="flex flex-col gap-2">
                <Label htmlFor={`${id}-stem`}>{t('quiz.stem')}</Label>
                <Input
                    aria-label={t('quiz.stem')}
                    id={`${id}-stem`}
                    value={question.stem}
                    onChange={(e) => set({ stem: e.target.value })}
                />
            </div>
            {question.options.length > 0 ? (
                <RadioGroup
                    value={question.correct === null ? 'none' : String(question.correct)}
                    onValueChange={(value) =>
                        set({ correct: value === 'none' ? null : Number(value) })
                    }
                >
                    {question.options.map((option, at) => (
                        // Options are plain strings with no identity: their place is their key.
                        <div key={at} className="flex items-center gap-2">
                            <RadioGroupItem
                                value={String(at)}
                                aria-label={t('quiz.markRight', { number: at + 1 })}
                            />
                            <Input
                                aria-label={t('quiz.option', { number: at + 1 })}
                                placeholder={t('quiz.option', { number: at + 1 })}
                                value={option}
                                onChange={(e) =>
                                    set({
                                        options: question.options.map((o, i) =>
                                            i === at ? e.target.value : o
                                        ),
                                    })
                                }
                            />
                            <MyButton
                                type="button"
                                buttonType="text"
                                scale="medium"
                                layoutVariant="icon"
                                aria-label={t('quiz.removeOption', { number: at + 1 })}
                                onClick={() => removeOption(at)}
                            >
                                <X size={16} />
                            </MyButton>
                        </div>
                    ))}
                    <div className="flex items-center gap-2">
                        <RadioGroupItem value="none" id={`${id}-poll`} />
                        <Label htmlFor={`${id}-poll`}>{t('quiz.poll')}</Label>
                    </div>
                </RadioGroup>
            ) : (
                <div className="flex flex-col gap-2">
                    <Label htmlFor={`${id}-answer`}>{t('quiz.typedAnswer')}</Label>
                    <Input
                        aria-label={t('quiz.typedAnswer')}
                        id={`${id}-answer`}
                        value={question.answer}
                        onChange={(e) => set({ answer: e.target.value })}
                    />
                    <p className="text-caption text-neutral-500">{t('quiz.typedHint')}</p>
                </div>
            )}
            {question.options.length < MAX_OPTIONS ? (
                <div>
                    <MyButton
                        type="button"
                        buttonType="text"
                        scale="small"
                        onClick={() => set({ options: [...question.options, ''] })}
                    >
                        <Plus size={14} />
                        {t('quiz.addOption')}
                    </MyButton>
                </div>
            ) : null}
            <div className="flex flex-col gap-2">
                <Label htmlFor={`${id}-explanation`}>{t('quiz.explanation')}</Label>
                <Input
                    aria-label={t('quiz.explanation')}
                    id={`${id}-explanation`}
                    value={question.explanation}
                    onChange={(e) => set({ explanation: e.target.value })}
                />
            </div>
        </fieldset>
    );
}

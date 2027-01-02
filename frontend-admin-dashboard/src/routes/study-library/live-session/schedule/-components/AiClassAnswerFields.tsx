import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';
import { AI_CLASS_ANSWERS, type AiClassAnswers } from '../../-services/ai-class';

/** Whether the AI teacher answers learners' questions in writing while the class goes on. */
export function AiClassAnswerFields({
    answers,
    inMeeting = false,
    onChange,
}: {
    answers: AiClassAnswers;
    /** In a Vacademy Meet class the teacher gets what an assistant gets elsewhere. */
    inMeeting?: boolean;
    onChange: (next: { answers: AiClassAnswers }) => void;
}) {
    const { t } = useAiClassText();
    return (
        <div className="flex flex-col gap-3 border-t border-neutral-100 pt-4">
            <p className="text-body font-semibold text-neutral-700">{t('answers.title')}</p>
            <RadioGroup
                value={answers}
                onValueChange={(next) => onChange({ answers: next as AiClassAnswers })}
                aria-label={t('answers.title')}
                className="flex flex-col gap-3"
            >
                {AI_CLASS_ANSWERS.map((choice) => (
                    <div key={choice} className="flex items-start gap-3">
                        <RadioGroupItem
                            id={`ai-class-answers-${choice}`}
                            value={choice}
                            className="mt-0.5"
                        />
                        <div>
                            <Label htmlFor={`ai-class-answers-${choice}`}>
                                {t(`answers.${choice}`)}
                            </Label>
                            <p className="text-caption text-neutral-500">
                                {t(`${inMeeting ? 'meeting.' : ''}answers.${choice}Hint`)}
                            </p>
                        </div>
                    </div>
                ))}
            </RadioGroup>
            <p className="text-caption text-neutral-600">
                {t(inMeeting ? 'meeting.answers.private' : 'answers.private')}
            </p>
        </div>
    );
}

import { useEffect } from 'react';
import { useFormContext, useWatch } from 'react-hook-form';
import { Robot } from '@phosphor-icons/react';
import type { z } from 'zod';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';
import type { CalendarBatch } from '../../-components/calendar/calendar-utils';
import { RecurringType } from '../../-constants/enums';
import { useAiClassAvailability } from '../../-services/ai-class';
import { MEETING_AI, type MeetingAi } from '../../-utils/ai-class';
import type { sessionFormSchema } from '../-schema/schema';
import { AiClassEditor } from './AiClassFields';
import { SectionCard } from './SectionCard';

type FormValues = z.infer<typeof sessionFormSchema>;

/** Step 1, Vacademy Meet only: is the AI teacher in this class, and who teaches it. */
export function AiClassMeetFields({
    batches,
    saveError,
}: {
    batches: CalendarBatch[];
    /** Why the last save of what she does was refused. */
    saveError: string | null;
}) {
    const { t } = useAiClassText();
    const { control, setValue, clearErrors } = useFormContext<FormValues>();
    const choice = useWatch({ control, name: 'bbbAiClass' }) ?? 'OFF';
    const repeats = useWatch({ control, name: 'meetingType' }) === RecurringType.WEEKLY;
    const isOff = useAiClassAvailability().data?.meeting !== true;

    // What one kind of class needs prepared, the other may not: an old complaint goes with the choice.
    useEffect(() => clearErrors('aiClass'), [choice, clearErrors]);

    return (
        <SectionCard
            icon={<Robot size={18} />}
            title={t('meeting.title')}
            description={t('meeting.description')}
        >
            <div className="flex flex-col gap-6">
                <RadioGroup
                    value={choice}
                    onValueChange={(next) =>
                        setValue('bbbAiClass', next as MeetingAi, { shouldDirty: true })
                    }
                    aria-label={t('meeting.who')}
                    className="flex flex-col gap-3"
                >
                    {MEETING_AI.map((option) => (
                        <div key={option} className="flex items-start gap-3">
                            <RadioGroupItem
                                id={`meeting-ai-${option}`}
                                value={option}
                                // Switched off since: she can be taken out, not put in.
                                disabled={isOff && option !== 'OFF' && option !== choice}
                                className="mt-0.5"
                            />
                            <div>
                                <Label htmlFor={`meeting-ai-${option}`}>
                                    {t(`meeting.${option}`)}
                                </Label>
                                <p className="text-caption text-neutral-500">
                                    {t(`meeting.${option}Hint`)}
                                </p>
                            </div>
                        </div>
                    ))}
                </RadioGroup>
                {choice === 'OFF' ? null : (
                    <div className="flex flex-col gap-3 border-t border-neutral-100 pt-4">
                        {repeats ? (
                            <p className="text-caption text-neutral-600">{t('meeting.repeats')}</p>
                        ) : null}
                        <AiClassEditor batches={batches} saveError={saveError} meeting={choice} />
                    </div>
                )}
            </div>
        </SectionCard>
    );
}

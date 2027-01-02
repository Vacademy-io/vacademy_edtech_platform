import { useEffect } from 'react';
import { useFormContext, useWatch } from 'react-hook-form';
import { AiMark } from '@/components/design-system/ai-mark';
import type { z } from 'zod';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { WarningNote } from '../../-components/ai-class/AiClassBits';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';
import type { CalendarBatch } from '../../-components/calendar/calendar-utils';
import { RecurringType } from '../../-constants/enums';
import { useAiClassAvailability } from '../../-services/ai-class';
import { MEETING_AI, meetingAiOf, type MeetingAi } from '../../-utils/ai-class';
import type { sessionFormSchema } from '../-schema/schema';
import { AiClassEditor } from './AiClassFields';
import { SectionCard } from './SectionCard';

type FormValues = z.infer<typeof sessionFormSchema>;

/** Step 1, Vacademy Meet only: is the AI teacher in this class, and who teaches it. */
export function AiClassMeetFields({
    batches,
    saveError,
    hostsSeeCount,
}: {
    batches: CalendarBatch[];
    /** Why the last save of what she does was refused. */
    saveError: string | null;
    /** The institute's own setting, for a class that says nothing about it. */
    hostsSeeCount?: boolean;
}) {
    const { t } = useAiClassText();
    const { control, setValue, clearErrors, formState } = useFormContext<FormValues>();
    const choice = useWatch({ control, name: 'bbbAiClass' }) ?? 'OFF';
    const saved = meetingAiOf(formState.defaultValues?.bbbAiClass);
    // A date of this class is on right now.
    const locked = useWatch({ control, name: 'aiClass' })?.locked === true;
    const countHidden =
        (useWatch({ control, name: 'bbbHostShowParticipantCount' }) ?? hostsSeeCount) === false;
    const repeats = useWatch({ control, name: 'meetingType' }) === RecurringType.WEEKLY;
    const isOff = useAiClassAvailability().data?.meeting !== true;

    // What one kind of class needs prepared, the other may not: an old complaint goes with the choice.
    useEffect(() => clearErrors('aiClass'), [choice, clearErrors]);

    return (
        <SectionCard
            icon={<AiMark size={18} />}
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
                                // Switched off since, or being given right now: she can be taken out
                                // and put back as she was, not given another part.
                                disabled={
                                    (isOff || locked) &&
                                    option !== 'OFF' &&
                                    option !== choice &&
                                    option !== saved
                                }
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
                {locked ? (
                    <p className="text-caption text-neutral-600">{t('meeting.locked')}</p>
                ) : null}
                {choice === 'OFF' ? null : (
                    <div className="flex flex-col gap-3 border-t border-neutral-100 pt-4">
                        {repeats ? (
                            <p className="text-caption text-neutral-600">{t('meeting.repeats')}</p>
                        ) : null}
                        {countHidden ? <WarningNote>{t('meeting.countShown')}</WarningNote> : null}
                        <AiClassEditor batches={batches} saveError={saveError} meeting={choice} />
                    </div>
                )}
            </div>
        </SectionCard>
    );
}

import { useCallback, useEffect, useMemo, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useWatch, type UseFormReturn } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import type { z } from 'zod';
import {
    RecurringType,
    SessionPlatform,
    SessionType,
    StreamingPlatform,
} from '../../-constants/enums';
import {
    hasAiClassSetup,
    rememberAiClassSetup,
    saveAiClassSetup,
    useAiClassAvailability,
} from '../../-services/ai-class';
import {
    isAiClassLinkType,
    refusalReason,
    refusalSentence,
    setupRequest,
} from '../../-utils/ai-class';
import { buildStreamingOptions } from '../-constants/options';
import type { sessionFormSchema } from '../-schema/schema';

type FormValues = z.infer<typeof sessionFormSchema>;
type StreamingOption = ReturnType<typeof buildStreamingOptions>[number];

/**
 * The platforms step 1 may offer.
 *
 * The server keeps the platform a one-time class was first saved with on its date, whatever the
 * class is changed to later. So "AI class" is offered only while the class is not saved yet, and
 * a saved AI class offers nothing else.
 */
export const offerAiClass = (
    options: StreamingOption[],
    aiClass: StreamingOption | undefined,
    { isSaved, isAiClass, enabled }: { isSaved: boolean; isAiClass: boolean; enabled: boolean }
): StreamingOption[] => {
    if (!aiClass) return options;
    if (isSaved && isAiClass) return [aiClass];
    // Already chosen: it stays in the list even if the answer changes while the form is open.
    return !isSaved && (enabled || isAiClass) ? [...options, aiClass] : options;
};

/** Everything step 1 needs to know about the AI class platform, kept out of the form itself. */
export function useAiClassStep(form: UseFormReturn<FormValues>) {
    const { t } = useTranslation(['studyLibraryAiClass', 'studyLibraryOptions']);
    const queryClient = useQueryClient();
    const { control, setValue, getValues } = form;
    const isAiClass = isAiClassLinkType(useWatch({ control, name: 'sessionPlatform' }));
    const isSaved = !!useWatch({ control, name: 'id' });
    const enabled = useAiClassAvailability().data?.enabled;
    const [saveError, setSaveError] = useState<string | null>(null);

    // An AI class is live, given once, online, and has neither a link nor a player.
    useEffect(() => {
        if (!isAiClass) return;
        setValue('defaultLink', '');
        setValue('meetingType', RecurringType.ONCE);
        setValue('sessionType', SessionType.LIVE);
        setValue('streamingType', SessionPlatform.EMBED_IN_APP);
        setValue('allowRewind', false);
        setValue('allowPause', false);
        if (getValues('deliveryMode')) {
            setValue('deliveryMode', 'ONLINE');
            setValue('venueId', '');
        }
    }, [isAiClass, setValue, getValues]);

    const aiClassOption = useMemo(
        () =>
            buildStreamingOptions(t, { withAiClass: true }).find(
                (option) => option.value === StreamingPlatform.AI_CLASS
            ),
        [t]
    );
    const offer = (options: StreamingOption[]) =>
        offerAiClass(options, aiClassOption, { isSaved, isAiClass, enabled: enabled === true });

    /**
     * Saves what the class teaches, once the class itself is saved. False when it was refused:
     * the class would have nothing to teach, so the admin has to stay and put it right.
     */
    const save = useCallback(
        async (liveSessionId: string, data: FormValues): Promise<boolean> => {
            setSaveError(null);
            if (!isAiClassLinkType(data.sessionPlatform) || !data.aiClass) return true;
            // Switched off since this class was set up: its lessons cannot be changed, and the
            // block says so. The rest of the edit is still worth saving.
            if (enabled === false && hasAiClassSetup(queryClient, liveSessionId)) return true;
            // Being given: its lessons can no longer be changed, and the block says so.
            if (data.aiClass.locked) return true;
            try {
                const setup = await saveAiClassSetup(liveSessionId, setupRequest(data.aiClass));
                rememberAiClassSetup(queryClient, setup);
                return true;
            } catch (error) {
                if (refusalReason(error) === 'started') {
                    // It began while this form was open. Its lessons stay as they were and the
                    // rest of the edit is saved: say so, and show the lessons it really has.
                    toast.error(refusalSentence(error) ?? t('form.locked'));
                    setValue('aiClass', undefined);
                    void queryClient.invalidateQueries({
                        queryKey: ['ai-class', 'setup', liveSessionId],
                    });
                    return true;
                }
                const message = refusalSentence(error) ?? t('saved.failed');
                setSaveError(message);
                toast.error(message);
                // The refusal may be news: a lesson no longer prepared, or the feature switched
                // off. Ask again, so the block shows it.
                void queryClient.invalidateQueries({ queryKey: ['ai-class', 'lessons'] });
                void queryClient.invalidateQueries({ queryKey: ['ai-class', 'availability'] });
                return false;
            }
        },
        [enabled, queryClient, setValue, t]
    );

    return { isAiClass, isSaved, offer, save, saveError };
}

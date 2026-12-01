import { useTranslation } from 'react-i18next';
import { useVoiceInput } from '@/hooks/use-voice-input';
import {
    VoiceInputControls,
    VoiceInputStatusMessage,
} from '@/components/vacademy-assistant/VoiceInput';

/** The spoken words go after what is already in the box, never over it. */
export const appendSpoken = (current: string, spoken: string): string => {
    const text = spoken.trim();
    if (!text) return current;
    return current.trim() ? `${current.trimEnd()} ${text}` : text;
};

/**
 * A labelled box the admin can fill by speaking: the label, a microphone on its right, the field
 * itself, and the recording's status or error below it. The transcript is handed to `onSpoken`
 * for the admin to check; nothing is saved or sent by speaking. Where the browser cannot record,
 * the microphone is simply not shown.
 */
export function SpokenField({
    label,
    htmlFor,
    required,
    hint,
    onSpoken,
    children,
}: {
    label: string;
    htmlFor: string;
    required?: boolean;
    hint?: string;
    onSpoken: (text: string) => void;
    children: React.ReactNode;
}) {
    const { t } = useTranslation('engagementEnginesCreateIndex');
    const voice = useVoiceInput({ onTranscript: onSpoken });
    return (
        <div className="flex flex-col gap-1">
            <div className="flex min-h-9 items-center justify-between gap-2">
                <label htmlFor={htmlFor} className="text-subtitle font-regular">
                    {label}
                    {required && <span className="text-danger-600">*</span>}
                </label>
                <VoiceInputControls voice={voice} startLabel={t('speak.start', { field: label })} />
            </div>
            {children}
            {hint && <p className="text-caption text-neutral-500">{hint}</p>}
            <VoiceInputStatusMessage voice={voice} doneAnnouncement={t('speak.done')} />
        </div>
    );
}

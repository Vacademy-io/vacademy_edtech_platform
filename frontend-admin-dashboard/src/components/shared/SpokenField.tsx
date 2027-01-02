import type { ReactNode } from 'react';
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
 * A labelled box the admin can fill by speaking: the label, a microphone on its right (after any
 * `actions`), the field itself, and the recording's status or error below it. The transcript is
 * handed to `onSpoken` for the admin to check; nothing is saved or sent by speaking. Where the
 * browser cannot record, the microphone is simply not shown.
 */
export function SpokenField({
    label,
    htmlFor,
    required,
    hint,
    actions,
    labelClassName,
    disabled,
    onSpoken,
    children,
}: {
    label: string;
    htmlFor?: string;
    required?: boolean;
    hint?: ReactNode;
    /** Other controls for the label row, shown before the microphone. */
    actions?: ReactNode;
    /** Replaces the default label style, e.g. to match the `Label` used around it. */
    labelClassName?: string;
    disabled?: boolean;
    onSpoken: (text: string) => void;
    children: ReactNode;
}) {
    const { t } = useTranslation('dashboardIndex');
    const voice = useVoiceInput({ onTranscript: onSpoken });
    return (
        <div className="flex flex-col gap-1">
            <div className="flex min-h-9 items-center justify-between gap-2">
                <label htmlFor={htmlFor} className={labelClassName ?? 'text-subtitle font-regular'}>
                    {label}
                    {required && <span className="ms-0.5 text-danger-600">*</span>}
                </label>
                <div className="flex items-center gap-1">
                    {actions}
                    <VoiceInputControls
                        voice={voice}
                        disabled={disabled}
                        startLabel={t('assistant.voice.field.start', { field: label })}
                    />
                </div>
            </div>
            {children}
            {hint && <p className="text-caption text-neutral-500">{hint}</p>}
            <VoiceInputStatusMessage
                voice={voice}
                doneAnnouncement={t('assistant.voice.field.done')}
            />
        </div>
    );
}

import {
    type ReactNode,
    forwardRef,
    useCallback,
    useEffect,
    useId,
    useImperativeHandle,
    useRef,
    useState,
} from 'react';
import { useTranslation } from 'react-i18next';
import { FileCsv, Paperclip, PaperPlaneRight, SpinnerGap, X } from '@phosphor-icons/react';
import { Textarea } from '@/components/ui/textarea';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import { VoiceInputControls, VoiceInputStatusMessage } from './VoiceInput';
import type { VoiceInput } from '@/hooks/use-voice-input';
import type { AssistantAttachment } from './types';

/** Tallest the message box grows to (in px) before it scrolls; matches `max-h-40`. */
const MAX_HEIGHT_PX = 160;

/** True for the Enter that sends: not Shift+Enter and not an IME composition. */
export function isSendKey(event: {
    key: string;
    shiftKey: boolean;
    nativeEvent?: { isComposing?: boolean };
    keyCode?: number;
}): boolean {
    return (
        event.key === 'Enter' &&
        !event.shiftKey &&
        !event.nativeEvent?.isComposing &&
        event.keyCode !== 229
    );
}

export interface AssistantComposerProps {
    value: string;
    onChange: (value: string) => void;
    onSend: () => void;
    busy: boolean;
    chatbotName: string;
    voice: VoiceInput;
    /** Files attached for the next message, and how to add or remove one. Omitted = no attach button. */
    attachments?: AssistantAttachment[];
    attaching?: boolean;
    onAttach?: (file: File) => Promise<string | null>;
    onRemoveAttachment?: (id: string) => void;
    /** Extra controls at the start of the toolbar under the text (e.g. how the assistant works). */
    toolbarStart?: ReactNode;
}

/**
 * The panel's message box: one card with the text on top (grows to a few lines; Enter sends,
 * Shift+Enter adds a line) and a slim toolbar under it: attach and the extra controls at the start,
 * mic and Send at the end. Send is disabled while empty or busy.
 */
export const AssistantComposer = forwardRef<HTMLTextAreaElement, AssistantComposerProps>(
    function AssistantComposer(
        {
            value,
            onChange,
            onSend,
            busy,
            chatbotName,
            voice,
            attachments = [],
            attaching = false,
            onAttach,
            onRemoveAttachment,
            toolbarStart,
        },
        ref
    ) {
        const { t } = useTranslation('dashboardIndex');
        const id = useId();
        const inputRef = useRef<HTMLTextAreaElement>(null);
        useImperativeHandle(ref, () => inputRef.current as HTMLTextAreaElement);

        const fit = useCallback(() => {
            const el = inputRef.current;
            if (!el) return;
            // Auto-grow: the height follows the text (a measured, per-keystroke value).
            el.style.height = 'auto';
            el.style.height = `${Math.min(el.scrollHeight, MAX_HEIGHT_PX)}px`;
        }, []);
        useEffect(fit, [value, fit]);

        const fileRef = useRef<HTMLInputElement>(null);
        const [attachError, setAttachError] = useState<string | null>(null);
        const canSend = (value.trim() !== '' || attachments.length > 0) && !busy && !attaching;
        const pickFile = async (file: File | undefined) => {
            if (!file || !onAttach) return;
            setAttachError(null);
            setAttachError(await onAttach(file));
        };
        const send = () => {
            if (canSend) onSend();
        };

        return (
            <div className="shrink-0 bg-white px-3 pb-3 pt-2">
                <VoiceInputStatusMessage voice={voice} className="mb-2" />
                {attachError && (
                    <p role="alert" className="mb-2 px-1 text-caption text-danger-600">
                        {attachError}
                    </p>
                )}
                {(attachments.length > 0 || attaching) && (
                    <ul
                        className="mb-2 flex flex-wrap gap-1.5"
                        aria-label={t('assistant.panel.attach.listLabel')}
                    >
                        {attachments.map((a) => (
                            <li
                                key={a.id}
                                className="flex max-w-full items-center gap-1.5 rounded-md border border-neutral-200 bg-neutral-50 py-1 pe-1 ps-2 text-caption text-neutral-700"
                            >
                                <FileCsv
                                    size={14}
                                    className="shrink-0 text-success-600"
                                    aria-hidden="true"
                                />
                                <span className="truncate">{a.filename}</span>
                                <span className="shrink-0 text-neutral-400">
                                    {t('assistant.panel.attach.rows', { count: a.rowCount })}
                                </span>
                                {onRemoveAttachment && (
                                    <button
                                        type="button"
                                        onClick={() => onRemoveAttachment(a.id)}
                                        aria-label={t('assistant.panel.attach.remove', {
                                            name: a.filename,
                                        })}
                                        className="flex size-5 shrink-0 items-center justify-center rounded text-neutral-400 hover:bg-neutral-200 hover:text-neutral-700 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300"
                                    >
                                        <X size={12} aria-hidden="true" />
                                    </button>
                                )}
                            </li>
                        ))}
                        {attaching && (
                            <li
                                className="flex items-center gap-1.5 px-1 text-caption text-neutral-500"
                                role="status"
                            >
                                <SpinnerGap
                                    size={14}
                                    className="motion-safe:animate-spin"
                                    aria-hidden="true"
                                />
                                {t('assistant.panel.attach.uploading')}
                            </li>
                        )}
                    </ul>
                )}
                <form
                    onSubmit={(event) => {
                        event.preventDefault();
                        send();
                    }}
                    className="flex flex-col rounded-xl border border-neutral-200 bg-white shadow-sm transition-colors focus-within:border-primary-300 focus-within:ring-2 focus-within:ring-primary-100 motion-reduce:transition-none"
                >
                    <label htmlFor={`${id}-message`} className="sr-only">
                        {t('assistant.panel.composer.label', { chatbotName })}
                    </label>
                    <Textarea
                        ref={inputRef}
                        id={`${id}-message`}
                        rows={1}
                        value={value}
                        onChange={(event) => onChange(event.target.value)}
                        onKeyDown={(event) => {
                            if (isSendKey(event)) {
                                event.preventDefault();
                                send();
                            }
                        }}
                        placeholder={t('assistant.panel.composer.placeholder')}
                        aria-describedby={`${id}-hint`}
                        className="max-h-40 min-h-11 resize-none overflow-y-auto border-0 bg-transparent px-3 pb-1 pt-3 text-body shadow-none focus-visible:ring-0"
                    />
                    <div className="flex items-center justify-between gap-2 px-1.5 pb-1.5">
                        <div className="flex min-w-0 items-center gap-0.5">
                            {onAttach && (
                                <>
                                    <input
                                        ref={fileRef}
                                        type="file"
                                        accept=".csv,text/csv"
                                        className="sr-only"
                                        tabIndex={-1}
                                        aria-hidden="true"
                                        onChange={(event) => {
                                            void pickFile(event.target.files?.[0]);
                                            event.target.value = '';
                                        }}
                                    />
                                    <MyButton
                                        type="button"
                                        buttonType="text"
                                        scale="medium"
                                        layoutVariant="icon"
                                        disable={busy || attaching}
                                        onClick={() => fileRef.current?.click()}
                                        aria-label={t('assistant.panel.attach.button')}
                                        title={t('assistant.panel.attach.button')}
                                    >
                                        <Paperclip size={18} aria-hidden="true" />
                                    </MyButton>
                                </>
                            )}
                            {toolbarStart}
                        </div>
                        <div className="flex shrink-0 items-center gap-1">
                            <VoiceInputControls voice={voice} quiet />
                            <MyButton
                                type="submit"
                                buttonType="primary"
                                scale="medium"
                                layoutVariant="icon"
                                disable={!canSend}
                                aria-label={t('assistant.panel.actions.send')}
                                className={cn('rounded-full', !canSend && 'cursor-not-allowed')}
                            >
                                <PaperPlaneRight
                                    size={18}
                                    weight="fill"
                                    className="rtl:-scale-x-100"
                                    aria-hidden="true"
                                />
                            </MyButton>
                        </div>
                    </div>
                </form>
                {/* Read by screen readers with the message box; not shown, to keep the panel quiet. */}
                <p id={`${id}-hint`} className="sr-only">
                    {t('assistant.inputHint')}
                </p>
            </div>
        );
    }
);

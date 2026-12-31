import { useEffect, useId, useLayoutEffect, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { ArrowUp } from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { Textarea } from '@/components/ui/textarea';
import { Skeleton } from '@/components/ui/skeleton';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { ASSISTANT_CAPABILITIES } from '@/constants/urls';
import { useAssistDock } from '@/components/assist-dock/store';
import type { AssistantCapabilities } from './types';
import { useInstituteChatbotName } from './useInstituteChatbotName';
import { useEntitlement } from '@/lib/capabilities/use-entitlement';
import { pickStarters, starterPromptKey } from './launch-bar-starters';
import { VoiceInputControls, VoiceInputStatusMessage } from './VoiceInput';
import { useVoiceInput } from '@/hooks/use-voice-input';

/**
 * Dashboard composer. Sends through the same dock and session as the global assistant.
 * `flush` drops the top margin, for pages that space their sections with a gap.
 */
export function AssistantLaunchBar({ flush = false }: { flush?: boolean } = {}) {
    const surface = cn(
        'rounded-xl border border-neutral-200 bg-card px-4 py-3.5 md:px-5',
        !flush && 'mt-5'
    );
    const { t } = useTranslation('dashboardIndex');
    const chatbotName = useInstituteChatbotName();
    const entitlement = useEntitlement();
    const [question, setQuestion] = useState('');
    const inputRef = useRef<HTMLTextAreaElement>(null);
    const id = useId();
    const askAssistant = useAssistDock((s) => s.askAssistant);
    const setPanel = useAssistDock((s) => s.setPanel);
    // Spoken questions land in the box for the user to check and send.
    const voice = useVoiceInput({
        onTranscript: (text) => {
            setQuestion((current) => (current.trim() ? `${current.trimEnd()} ${text}` : text));
            requestAnimationFrame(() => inputRef.current?.focus());
        },
    });

    const {
        data: capabilities,
        isPending,
        isError,
        isFetching,
        refetch,
    } = useQuery<AssistantCapabilities>({
        queryKey: ['assistant-capabilities'],
        queryFn: async () => (await authenticatedAxiosInstance.get(ASSISTANT_CAPABILITIES)).data,
        staleTime: 5 * 60 * 1000,
    });

    // One line until the question needs more.
    useLayoutEffect(() => {
        const box = inputRef.current;
        if (!box) return;
        box.style.height = 'auto';
        box.style.height = `${box.scrollHeight}px`;
    }, [question]);

    // The composer (and its mic) shows only with capabilities; never record without it.
    const composerVisible = !!capabilities?.groups?.length;
    const cancelVoice = voice.cancel;
    useEffect(() => {
        if (!composerVisible) cancelVoice();
    }, [composerVisible, cancelVoice]);

    if (isPending) {
        return (
            <div className={surface} role="status" aria-label={t('assistant.loading')}>
                <span className="sr-only">{t('assistant.loading')}</span>
                <Skeleton className="h-6 w-72 max-w-full" />
                <Skeleton className="mt-2.5 h-11 w-full rounded-lg" />
                <div className="mt-2.5 flex gap-2" aria-hidden="true">
                    <Skeleton className="h-8 w-32 rounded-full" />
                    <Skeleton className="h-8 w-32 rounded-full" />
                </div>
            </div>
        );
    }

    if (isError && !capabilities) {
        return (
            <div className={cn(surface, 'flex flex-wrap items-center justify-between gap-3')}>
                <p role="status" className="text-body text-neutral-600">
                    {t('assistant.unavailable')}
                </p>
                <MyButton
                    buttonType="secondary"
                    scale="medium"
                    disable={isFetching}
                    onClick={() => void refetch()}
                >
                    {t('assistant.retry')}
                </MyButton>
            </div>
        );
    }

    if (!composerVisible) return null;

    // Plan filter (MANAGED only: group + the chip's own features) before the
    // four-slot cut, so the slots are backfilled with chips the institute can use.
    const suggestions = pickStarters(capabilities, entitlement);

    const submit = () => {
        const text = question.trim();
        if (!text) return;
        askAssistant(text);
        setQuestion('');
    };

    return (
        <section aria-labelledby={`${id}-heading`} className={surface}>
            <div className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1">
                <h2 id={`${id}-heading`} className="text-title text-neutral-900">
                    <AiMark
                        size={16}
                        className="me-2 inline-block align-baseline text-neutral-500"
                    />
                    {t('assistant.heading')}
                </h2>
                <span className="flex min-w-0 items-baseline gap-3">
                    <span className="hidden min-w-0 truncate text-caption text-neutral-500 sm:inline">
                        {chatbotName}
                    </span>
                    <button
                        type="button"
                        onClick={() => setPanel('assistant')}
                        className="shrink-0 rounded-sm text-body font-medium text-primary-600 underline-offset-4 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                    >
                        {t('assistant.openChat')}
                    </button>
                </span>
            </div>
            <p id={`${id}-description`} className="sr-only">
                {t('assistant.description')}
            </p>

            <form
                onSubmit={(event) => {
                    event.preventDefault();
                    submit();
                }}
                className="mt-2.5 flex items-end gap-1 rounded-lg border border-neutral-300 bg-card p-1 ps-3 transition-colors focus-within:border-primary-500 focus-within:ring-2 focus-within:ring-ring/20 hover:border-neutral-400"
            >
                <label htmlFor={`${id}-question`} className="sr-only">
                    {t('assistant.inputLabel', { chatbotName })}
                </label>
                <Textarea
                    ref={inputRef}
                    id={`${id}-question`}
                    value={question}
                    onChange={(event) => {
                        setQuestion(event.target.value);
                        if (voice.error) voice.clearError();
                    }}
                    onKeyDown={(event) => {
                        if (
                            event.key === 'Enter' &&
                            !event.shiftKey &&
                            !event.nativeEvent.isComposing &&
                            event.keyCode !== 229
                        ) {
                            event.preventDefault();
                            submit();
                        }
                    }}
                    placeholder={
                        suggestions[0]
                            ? t(starterPromptKey(suggestions[0].key, entitlement))
                            : t('assistant.placeholder')
                    }
                    aria-describedby={`${id}-description ${id}-hint`}
                    rows={1}
                    className="max-h-40 min-h-9 min-w-0 flex-1 resize-none border-0 bg-transparent px-0 py-2 placeholder:text-neutral-500 focus-visible:ring-0"
                />
                <span id={`${id}-hint`} className="sr-only">
                    {t('assistant.inputHint')}
                </span>
                <VoiceInputControls quiet voice={voice} />
                <MyButton
                    type="submit"
                    buttonType="primary"
                    scale="medium"
                    disable={!question.trim()}
                    aria-label={t('assistant.submit')}
                    title={t('assistant.inputHint')}
                    className="shrink-0"
                >
                    <span className="hidden sm:inline">{t('assistant.submit')}</span>
                    <ArrowUp size={16} aria-hidden="true" />
                </MyButton>
            </form>
            <VoiceInputStatusMessage voice={voice} className="mt-2" />

            {suggestions.length > 0 && (
                <div
                    className="mt-2.5 flex flex-wrap items-center gap-2"
                    role="group"
                    aria-label={t('assistant.suggestionsLabel')}
                >
                    {suggestions.map(({ key }) => (
                        <button
                            key={key}
                            type="button"
                            onClick={() => {
                                setQuestion(t(starterPromptKey(key, entitlement)));
                                inputRef.current?.focus();
                            }}
                            className="min-h-8 rounded-full border border-neutral-200 px-3 text-caption font-medium text-neutral-700 transition-colors hover:border-neutral-300 hover:bg-neutral-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                        >
                            {t(`assistant.starters.${key}.label`)}
                        </button>
                    ))}
                </div>
            )}
        </section>
    );
}

import { useEffect, useId, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { PaperPlaneRight, Sparkle, X } from '@phosphor-icons/react';
import { useAssistDock } from '@/components/assist-dock/store';
import { getTokenDecodedData, getTokenFromCookie } from '@/lib/auth/sessionUtility';
import { TokenKey } from '@/constants/auth/tokens';
import { firstNameOf } from './assistant-format';
import { turnOffersOff } from './help-offer';

/** How long the offer stays up when the user does nothing with it. */
export const HELP_OFFER_VISIBLE_MS = 30 * 1000;

/**
 * "Hi Asha, how may I help?" above the floating assistant button, with a box to type the
 * question straight away. Rendered by the floating button, so it shows only where that is.
 */
export function AssistantHelpOffer() {
    const { t } = useTranslation('dashboardIndex');
    const reason = useAssistDock((s) => s.helpOffer);
    const clearHelpOffer = useAssistDock((s) => s.clearHelpOffer);
    const askAssistant = useAssistDock((s) => s.askAssistant);
    const setPanel = useAssistDock((s) => s.setPanel);
    const [question, setQuestion] = useState('');
    const [engaged, setEngaged] = useState(false);
    const inputId = useId();

    const firstName = useMemo(() => {
        try {
            const token = getTokenFromCookie(TokenKey.accessToken);
            return token ? firstNameOf(getTokenDecodedData(token)?.fullname) : '';
        } catch {
            return '';
        }
    }, []);

    // Goes away by itself unless the user has started using it.
    useEffect(() => {
        if (!reason || engaged) return undefined;
        const timer = window.setTimeout(clearHelpOffer, HELP_OFFER_VISIBLE_MS);
        return () => window.clearTimeout(timer);
    }, [reason, engaged, clearHelpOffer]);

    useEffect(() => {
        if (!reason) {
            setQuestion('');
            setEngaged(false);
        }
    }, [reason]);

    if (!reason) return null;

    const send = () => {
        const text = question.trim();
        if (text) askAssistant(text);
        else setPanel('assistant');
        clearHelpOffer();
    };

    return (
        <div
            role="dialog"
            aria-labelledby={`${inputId}-title`}
            className="pointer-events-auto absolute bottom-full end-0 mb-3 w-80 rounded-xl border border-neutral-200 bg-white p-4 shadow-lg"
            onFocusCapture={() => setEngaged(true)}
        >
            <div className="flex items-start gap-3">
                <span className="flex size-8 shrink-0 items-center justify-center rounded-full bg-primary-50 text-primary-500">
                    <Sparkle size={16} weight="fill" aria-hidden="true" />
                </span>
                <div className="min-w-0 flex-1">
                    <p id={`${inputId}-title`} className="text-subtitle font-semibold text-neutral-800">
                        {firstName
                            ? t('assistant.helpOffer.title', { name: firstName })
                            : t('assistant.helpOffer.titleNoName')}
                    </p>
                    <p className="mt-0.5 text-caption text-neutral-500">
                        {t(
                            reason === 'stuck'
                                ? 'assistant.helpOffer.stuck'
                                : 'assistant.helpOffer.dashboard'
                        )}
                    </p>
                </div>
                <button
                    type="button"
                    aria-label={t('assistant.helpOffer.dismiss')}
                    onClick={clearHelpOffer}
                    className="flex size-6 shrink-0 items-center justify-center rounded-md text-neutral-400 transition-colors hover:bg-neutral-100 hover:text-neutral-600 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300 motion-reduce:transition-none"
                >
                    <X size={12} aria-hidden="true" />
                </button>
            </div>
            <form
                className="mt-3 flex items-center gap-2"
                onSubmit={(event) => {
                    event.preventDefault();
                    send();
                }}
            >
                <label htmlFor={inputId} className="sr-only">
                    {t('assistant.helpOffer.inputLabel')}
                </label>
                <input
                    id={inputId}
                    value={question}
                    onChange={(event) => {
                        setEngaged(true);
                        setQuestion(event.target.value);
                    }}
                    placeholder={t('assistant.helpOffer.placeholder')}
                    className="h-9 min-w-0 flex-1 rounded-lg border border-neutral-300 px-3 text-body text-neutral-800 placeholder:text-neutral-400 focus:border-primary-300 focus:outline-none focus:ring-2 focus:ring-primary-100"
                />
                <button
                    type="submit"
                    aria-label={t('assistant.helpOffer.send')}
                    className="flex size-9 shrink-0 items-center justify-center rounded-lg bg-primary-500 text-white transition-colors hover:bg-primary-600 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300 focus-visible:ring-offset-1 motion-reduce:transition-none"
                >
                    <PaperPlaneRight size={16} weight="fill" aria-hidden="true" />
                </button>
            </form>
            <button
                type="button"
                onClick={() => {
                    turnOffersOff();
                    clearHelpOffer();
                }}
                className="mt-2 rounded-sm text-caption text-neutral-500 hover:text-neutral-700 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300"
            >
                {t('assistant.helpOffer.stop')}
            </button>
        </div>
    );
}

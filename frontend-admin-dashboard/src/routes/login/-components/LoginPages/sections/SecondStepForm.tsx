/**
 * The second sign-in step: a 6-digit code (email, WhatsApp or an authenticator app) or a
 * recovery code. Shown only when auth-service answers a sign-in with a challenge.
 *
 * Plain elements and Tailwind only: the classroom phone page uses this too and has a size budget.
 */
import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import {
    sendSignInCode,
    SignInStepError,
    verifySignInStep,
    type SecondStepChallenge,
    type SecondStepChannel,
    type SecondStepMethod,
    type SignInTokens,
} from '@/lib/auth/sign-in-step';

export const RESEND_WAIT_SECONDS = 30;
const CODE_LENGTH = 6;

export const SECOND_STEP_TEXT = {
    title: 'Check it is you',
    sentEmail: (hint?: string | null) =>
        hint ? `We sent a code to ${hint}` : 'We sent a code to your email',
    sentWhatsApp: (hint?: string | null) =>
        hint ? `We sent a code to ${hint} on WhatsApp` : 'We sent a code to your WhatsApp',
    totp: 'Enter the 6-digit code from your authenticator app',
    recovery: 'Enter one of your recovery codes',
    codeLabel: 'Code',
    recoveryLabel: 'Recovery code',
    verify: 'Continue',
    verifying: 'Checking…',
    resend: 'Send a new code',
    resendIn: (seconds: number) => `Send a new code in ${seconds}s`,
    useEmail: 'Send the code by email instead',
    useWhatsApp: 'Send by WhatsApp instead',
    useTotp: 'Use authenticator app',
    useRecovery: 'Use a recovery code',
    remember: 'Remember this device for 30 days',
    back: 'Back',
    signInAgain: 'Sign in again',
    wrongCode: "That code didn't work",
    triesLeft: (count: number) => (count === 1 ? '1 try left' : `${count} tries left`),
    expired: 'This sign-in has timed out. Please sign in again.',
    held: (wait: string) => `Too many tries. Try again in ${wait}.`,
    heldNoTime: 'Too many tries. Please wait a few minutes and try again.',
    tooSoon: 'Please wait before asking for another code.',
    unsupported: 'This version cannot finish sign-in. Please refresh the page, or update the app.',
    noConnection: 'No connection. Check your internet and try again.',
    failed: 'Something went wrong. Please try again.',
    notSent: 'We could not send the code. Please try again.',
};

const formatWait = (seconds: number): string => {
    const minutes = Math.floor(seconds / 60);
    const rest = seconds % 60;
    return minutes > 0 ? `${minutes}:${String(rest).padStart(2, '0')}` : `${rest}s`;
};

const isChannel = (method: SecondStepMethod): method is SecondStepChannel =>
    method === 'EMAIL' || method === 'WHATSAPP';

export interface SecondStepApi {
    send: typeof sendSignInCode;
    verify: typeof verifySignInStep;
}

const DEFAULT_API: SecondStepApi = { send: sendSignInCode, verify: verifySignInStep };

export interface SecondStepFormProps {
    challenge: SecondStepChallenge;
    /** Called with the tokens once the code is accepted. */
    onSignedIn: (tokens: SignInTokens) => void | Promise<void>;
    /** Back to the password (or other) sign-in. */
    onBack: () => void;
    /** Defaults to the app's backend. */
    baseUrl?: string;
    /** For tests. */
    api?: SecondStepApi;
    className?: string;
}

export function SecondStepForm({
    challenge,
    onSignedIn,
    onBack,
    baseUrl,
    api = DEFAULT_API,
    className,
}: SecondStepFormProps) {
    const methods = useMemo<SecondStepMethod[]>(
        () => (challenge.methods.length ? challenge.methods : ['EMAIL']),
        [challenge.methods]
    );
    // The server lists its preferred method first; a code by email or WhatsApp is already sent.
    const [method, setMethod] = useState<SecondStepMethod>(methods[0] ?? 'EMAIL');
    const [code, setCode] = useState('');
    const [remember, setRemember] = useState(false);
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const [expired, setExpired] = useState(false);
    const [resendIn, setResendIn] = useState(
        isChannel(methods[0] ?? 'EMAIL') ? RESEND_WAIT_SECONDS : 0
    );
    const [heldFor, setHeldFor] = useState(0);
    const inputRef = useRef<HTMLInputElement>(null);
    const submitting = useRef(false);

    const ticking = resendIn > 0 || heldFor > 0;
    useEffect(() => {
        if (!ticking) return;
        const timer = setInterval(() => {
            setResendIn((left) => Math.max(0, left - 1));
            setHeldFor((left) => Math.max(0, left - 1));
        }, 1000);
        return () => clearInterval(timer);
    }, [ticking]);

    useEffect(() => {
        if (heldFor === 0 && error?.startsWith('Too many tries. Try again in')) setError(null);
    }, [heldFor, error]);

    useEffect(() => {
        inputRef.current?.focus();
    }, [method]);

    const showFailure = useCallback((failure: unknown) => {
        if (!(failure instanceof SignInStepError)) {
            setError(SECOND_STEP_TEXT.failed);
            return;
        }
        switch (failure.kind) {
            case 'WRONG_CODE':
                setError(
                    failure.attemptsLeft !== null
                        ? `${SECOND_STEP_TEXT.wrongCode}. ${SECOND_STEP_TEXT.triesLeft(failure.attemptsLeft)}.`
                        : SECOND_STEP_TEXT.wrongCode
                );
                break;
            case 'EXPIRED':
                setExpired(true);
                setError(SECOND_STEP_TEXT.expired);
                break;
            case 'HELD':
                if (failure.retryAfter) {
                    const wait = Math.ceil(failure.retryAfter);
                    setHeldFor(wait);
                    setError(SECOND_STEP_TEXT.held(formatWait(wait)));
                } else {
                    setError(SECOND_STEP_TEXT.heldNoTime);
                }
                break;
            case 'TOO_SOON':
                setResendIn(Math.ceil(failure.retryAfter ?? RESEND_WAIT_SECONDS));
                setError(SECOND_STEP_TEXT.tooSoon);
                break;
            case 'UNSUPPORTED_CLIENT':
                setError(SECOND_STEP_TEXT.unsupported);
                break;
            case 'NETWORK':
                setError(SECOND_STEP_TEXT.noConnection);
                break;
            default:
                setError(SECOND_STEP_TEXT.failed);
        }
    }, []);

    // Keep the "held" message counting down with the timer.
    useEffect(() => {
        if (heldFor > 0) setError(SECOND_STEP_TEXT.held(formatWait(heldFor)));
    }, [heldFor]);

    const sendCode = async (channel: SecondStepChannel) => {
        setError(null);
        setBusy(true);
        try {
            await api.send(challenge.challenge, channel, baseUrl);
            setResendIn(RESEND_WAIT_SECONDS);
        } catch (failure) {
            if (failure instanceof SignInStepError && failure.kind !== 'NETWORK') {
                showFailure(failure);
            } else {
                setError(SECOND_STEP_TEXT.notSent);
            }
        } finally {
            setBusy(false);
        }
    };

    const switchTo = (next: SecondStepMethod) => {
        setMethod(next);
        setCode('');
        setError(null);
        if (isChannel(next)) void sendCode(next);
    };

    const verify = async (value: string) => {
        if (submitting.current || expired || heldFor > 0) return;
        submitting.current = true;
        setBusy(true);
        setError(null);
        try {
            const tokens = await api.verify(
                {
                    challenge: challenge.challenge,
                    method,
                    code: value,
                    rememberDevice: remember,
                },
                baseUrl
            );
            await onSignedIn(tokens);
        } catch (failure) {
            setCode('');
            showFailure(failure);
            inputRef.current?.focus();
        } finally {
            submitting.current = false;
            setBusy(false);
        }
    };

    const isRecovery = method === 'RECOVERY';

    const onCodeChange = (raw: string) => {
        if (isRecovery) {
            setCode(raw.trim().slice(0, 32));
            return;
        }
        const digits = raw.replace(/\D/g, '').slice(0, CODE_LENGTH);
        setCode(digits);
        if (digits.length === CODE_LENGTH) void verify(digits);
    };

    const onSubmit = (event: FormEvent) => {
        event.preventDefault();
        const ready = isRecovery ? code.length > 0 : code.length === CODE_LENGTH;
        if (ready) void verify(code);
    };

    const prompt = (() => {
        switch (method) {
            case 'EMAIL':
                return SECOND_STEP_TEXT.sentEmail(challenge.email_hint);
            case 'WHATSAPP':
                return SECOND_STEP_TEXT.sentWhatsApp(challenge.phone_hint);
            case 'TOTP':
                return SECOND_STEP_TEXT.totp;
            default:
                return SECOND_STEP_TEXT.recovery;
        }
    })();

    const switches: { to: SecondStepMethod; label: string }[] = [];
    if (method !== 'EMAIL' && methods.includes('EMAIL')) {
        switches.push({ to: 'EMAIL', label: SECOND_STEP_TEXT.useEmail });
    }
    if (method !== 'WHATSAPP' && methods.includes('WHATSAPP')) {
        switches.push({ to: 'WHATSAPP', label: SECOND_STEP_TEXT.useWhatsApp });
    }
    if (method !== 'TOTP' && methods.includes('TOTP')) {
        switches.push({ to: 'TOTP', label: SECOND_STEP_TEXT.useTotp });
    }
    if (method !== 'RECOVERY' && methods.includes('RECOVERY')) {
        switches.push({ to: 'RECOVERY', label: SECOND_STEP_TEXT.useRecovery });
    }

    const linkClass =
        'text-left text-sm font-medium text-primary-500 hover:underline disabled:cursor-not-allowed disabled:text-neutral-400 disabled:no-underline';
    const locked = busy || expired || heldFor > 0;

    return (
        <section
            className={`flex w-full flex-col gap-4 ${className ?? ''}`}
            data-state="second-step"
        >
            <header className="flex flex-col gap-1">
                <h2 className="text-lg font-semibold text-neutral-900">{SECOND_STEP_TEXT.title}</h2>
                <p className="text-sm text-neutral-600" data-testid="second-step-prompt">
                    {prompt}
                </p>
            </header>

            {expired ? (
                <>
                    <p role="alert" className="text-sm text-danger-600">
                        {error}
                    </p>
                    <button
                        type="button"
                        onClick={onBack}
                        className="w-full rounded-lg bg-primary-500 px-4 py-2.5 text-sm font-semibold text-white hover:bg-primary-600"
                    >
                        {SECOND_STEP_TEXT.signInAgain}
                    </button>
                </>
            ) : (
                <form onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
                    <label className="flex flex-col gap-1.5">
                        <span className="text-sm font-medium text-neutral-700">
                            {isRecovery
                                ? SECOND_STEP_TEXT.recoveryLabel
                                : SECOND_STEP_TEXT.codeLabel}
                        </span>
                        <input
                            ref={inputRef}
                            value={code}
                            onChange={(event) => onCodeChange(event.target.value)}
                            disabled={locked}
                            name="second-step-code"
                            type="text"
                            inputMode={isRecovery ? 'text' : 'numeric'}
                            autoComplete="one-time-code"
                            autoCapitalize="none"
                            spellCheck={false}
                            maxLength={isRecovery ? 32 : undefined}
                            placeholder={isRecovery ? 'xxxx-xxxx' : '123456'}
                            className={`w-full rounded-lg border border-neutral-300 bg-white px-3 py-2.5 text-neutral-900 outline-none focus:border-primary-500 focus:ring-1 focus:ring-primary-500 disabled:bg-neutral-50 ${
                                isRecovery ? 'text-base' : 'text-center text-xl tracking-[0.4em]'
                            }`}
                        />
                    </label>

                    <label className="flex items-center gap-2 text-sm text-neutral-700">
                        <input
                            type="checkbox"
                            checked={remember}
                            onChange={(event) => setRemember(event.target.checked)}
                            className="size-4 accent-primary-500"
                        />
                        {SECOND_STEP_TEXT.remember}
                    </label>

                    {error && (
                        <p role="alert" className="text-sm text-danger-600">
                            {error}
                        </p>
                    )}

                    <button
                        type="submit"
                        disabled={
                            locked || (isRecovery ? code.length === 0 : code.length !== CODE_LENGTH)
                        }
                        className="w-full rounded-lg bg-primary-500 px-4 py-2.5 text-sm font-semibold text-white hover:bg-primary-600 disabled:cursor-not-allowed disabled:opacity-60"
                    >
                        {busy ? SECOND_STEP_TEXT.verifying : SECOND_STEP_TEXT.verify}
                    </button>

                    <div className="flex flex-col gap-2">
                        {isChannel(method) && (
                            <button
                                type="button"
                                className={linkClass}
                                disabled={locked || resendIn > 0}
                                onClick={() => void sendCode(method)}
                            >
                                {resendIn > 0
                                    ? SECOND_STEP_TEXT.resendIn(resendIn)
                                    : SECOND_STEP_TEXT.resend}
                            </button>
                        )}
                        {switches.map((option) => (
                            <button
                                key={option.to}
                                type="button"
                                className={linkClass}
                                disabled={busy}
                                onClick={() => switchTo(option.to)}
                            >
                                {option.label}
                            </button>
                        ))}
                        <button
                            type="button"
                            className="text-left text-sm font-medium text-neutral-600 hover:underline"
                            onClick={onBack}
                        >
                            {SECOND_STEP_TEXT.back}
                        </button>
                    </div>
                </form>
            )}
        </section>
    );
}

/** The form in a centred card, for full-page sign-in screens. */
export function SecondStepCard(props: SecondStepFormProps) {
    return (
        <div className="flex min-h-screen w-full items-center justify-center bg-neutral-50 px-4 py-6">
            <div className="w-full max-w-md rounded-xl border border-neutral-200 bg-white p-6 sm:p-8">
                <SecondStepForm {...props} />
            </div>
        </div>
    );
}

/**
 * The second sign-in step: a 6-digit code (email, WhatsApp or an authenticator app) or a
 * recovery code. Shown only when auth-service answers a sign-in with a challenge.
 *
 * Plain elements and Tailwind only: the classroom phone page uses this too and has a size budget.
 */
import {
    useCallback,
    useEffect,
    useMemo,
    useRef,
    useState,
    type ComponentType,
    type FormEvent,
} from 'react';
import {
    getSupportRecord,
    sendSignInCode,
    SignInStepError,
    verifySignInStep,
    type SecondStepChallenge,
    type SecondStepChannel,
    type SecondStepMethod,
    type SignInTokens,
} from '@/lib/auth/sign-in-step';
import type { SupportSignInApi, SupportSignInFormProps } from './SupportSignInForm';
import { MyButton } from '@/components/design-system/button';

/** Used when the server does not say how long to wait before another code. */
export const RESEND_WAIT_SECONDS = 30;
const CODE_LENGTH = 6;

export const SECOND_STEP_TEXT = {
    title: 'Check it is you',
    sendingEmail: (hint?: string | null) =>
        hint ? `Sending a code to ${hint}…` : 'Sending a code to your email…',
    sendingWhatsApp: (hint?: string | null) =>
        hint ? `Sending a code to ${hint} on WhatsApp…` : 'Sending a code to your WhatsApp…',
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
    send: 'Send the code',
    resend: 'Send a new code',
    resendIn: (seconds: number) => `Send a new code in ${seconds}s`,
    useEmail: 'Get a code by email',
    useWhatsApp: 'Get a code on WhatsApp',
    useTotp: 'Use authenticator app',
    useRecovery: 'Use a recovery code',
    remember: 'Remember this device for 30 days',
    back: 'Back',
    signInAgain: 'Sign in again',
    wrongCode: "That code didn't work. Please try again.",
    expired: 'This sign-in has ended. Please sign in again.',
    held: 'Too many wrong codes. Please wait a few minutes, then sign in again.',
    tooSoon: 'Please wait a little before asking for another code.',
    sendFirst: 'Ask for a code first, or choose another way to verify.',
    sessionLimit:
        'You are signed in on too many devices. Sign out on one of them, then sign in again.',
    unsupported: 'This version cannot finish sign-in. Please refresh the page, or update the app.',
    noConnection: 'No connection. Check your internet and try again.',
    failed: 'Something went wrong. Please try again.',
    notSent: 'We could not send the code. Please try again.',
    noCodeYet: 'No code has been sent.',
    cannotEmail: (hint?: string | null) =>
        hint ? `We cannot send email to ${hint}.` : 'We cannot send email to your address.',
    cannotWhatsApp: 'WhatsApp codes are not available at your institute.',
    otherWay: 'Choose another way below, or ask',
    noOtherWay: 'Please ask',
    correctAddress:
        "your institute's administrator to put a working email address on your account.",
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
    /**
     * The code was right but the account is on too many devices (no tokens were given). Without
     * this the form explains it and offers to sign in again.
     */
    onSessionLimit?: (activeSessions: unknown[]) => void;
    /** Defaults to the app's backend. */
    baseUrl?: string;
    /** For tests. */
    api?: SecondStepApi;
    /** For tests. */
    supportApi?: SupportSignInApi;
    /**
     * The support sign-in screen and the name of its link. Without it support sign-in is not
     * offered, whatever the server says: a page with a size budget leaves it out.
     */
    supportForm?: { Form: ComponentType<SupportSignInFormProps>; title: string };
    className?: string;
}

export function SecondStepForm({
    challenge,
    onSignedIn,
    onBack,
    onSessionLimit,
    baseUrl,
    api = DEFAULT_API,
    supportApi,
    supportForm,
    className,
}: SecondStepFormProps) {
    const methods = useMemo<SecondStepMethod[]>(
        () => (challenge.methods.length ? challenge.methods : ['EMAIL']),
        [challenge.methods]
    );
    // The server lists the authenticator app first when there is one. A code by email or WhatsApp
    // is not sent with the challenge: the form asks for it.
    const [method, setMethod] = useState<SecondStepMethod>(methods[0] ?? 'EMAIL');
    const [code, setCode] = useState('');
    const [remember, setRemember] = useState(false);
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState<string | null>(null);
    // The sign-in cannot go on (ended, held, too many devices): only "sign in again" is left.
    const [ended, setEnded] = useState(false);
    const [sent, setSent] = useState<Partial<Record<SecondStepChannel, true>>>({});
    // The last try to send there failed: the form must not go on saying a code is on its way.
    const [unsent, setUnsent] = useState<Partial<Record<SecondStepChannel, boolean>>>({});
    const [hints, setHints] = useState({
        email: challenge.email_hint ?? null,
        phone: challenge.phone_hint ?? null,
    });
    const [resendIn, setResendIn] = useState(0);
    // A browser that has used support sign-in opens on it, so the account is not sent a code.
    const [support, setSupport] = useState(
        () =>
            challenge.support_sign_in === true &&
            supportForm !== undefined &&
            getSupportRecord() !== null
    );
    const inputRef = useRef<HTMLInputElement>(null);
    const submitting = useRef(false);
    const autoSent = useRef(false);

    useEffect(() => {
        if (resendIn <= 0) return;
        const timer = setInterval(() => setResendIn((left) => Math.max(0, left - 1)), 1000);
        return () => clearInterval(timer);
    }, [resendIn > 0]); // eslint-disable-line react-hooks/exhaustive-deps

    useEffect(() => {
        inputRef.current?.focus();
    }, [method, support]);

    const showFailure = useCallback(
        (failure: unknown) => {
            if (!(failure instanceof SignInStepError)) {
                setError(SECOND_STEP_TEXT.failed);
                return;
            }
            switch (failure.kind) {
                case 'WRONG_CODE':
                case 'FRESH_CODE_REQUIRED':
                    setError(SECOND_STEP_TEXT.wrongCode);
                    break;
                case 'EXPIRED':
                    setEnded(true);
                    setError(SECOND_STEP_TEXT.expired);
                    break;
                case 'HELD':
                    setEnded(true);
                    setError(SECOND_STEP_TEXT.held);
                    break;
                case 'SESSION_LIMIT':
                    if (onSessionLimit) {
                        onSessionLimit(failure.activeSessions);
                        return;
                    }
                    setEnded(true);
                    setError(SECOND_STEP_TEXT.sessionLimit);
                    break;
                case 'TOO_SOON':
                    setResendIn(Math.ceil(failure.retryAfter ?? RESEND_WAIT_SECONDS));
                    setError(SECOND_STEP_TEXT.tooSoon);
                    break;
                case 'METHOD_UNAVAILABLE':
                    setError(SECOND_STEP_TEXT.sendFirst);
                    break;
                case 'UNSUPPORTED_CLIENT':
                    setError(SECOND_STEP_TEXT.unsupported);
                    break;
                case 'NETWORK':
                    setError(SECOND_STEP_TEXT.noConnection);
                    break;
                case 'NOT_SENT':
                    setError(SECOND_STEP_TEXT.notSent);
                    break;
                default:
                    setError(SECOND_STEP_TEXT.failed);
            }
        },
        [onSessionLimit]
    );

    const cannotReach = (channel: SecondStepChannel): string => {
        const why =
            channel === 'EMAIL'
                ? SECOND_STEP_TEXT.cannotEmail(hints.email)
                : SECOND_STEP_TEXT.cannotWhatsApp;
        const next = methods.length > 1 ? SECOND_STEP_TEXT.otherWay : SECOND_STEP_TEXT.noOtherWay;
        return `${why} ${next} ${SECOND_STEP_TEXT.correctAddress}`;
    };

    const sendCode = async (channel: SecondStepChannel) => {
        setError(null);
        setUnsent((before) => ({ ...before, [channel]: false }));
        setBusy(true);
        try {
            const answer = await api.send(challenge.challenge, channel, baseUrl);
            setSent((before) => ({ ...before, [channel]: true }));
            setHints((before) => ({
                email: answer?.emailHint ?? before.email,
                phone: answer?.phoneHint ?? before.phone,
            }));
            setResendIn(Math.ceil(answer?.resendAfter ?? RESEND_WAIT_SECONDS));
        } catch (failure) {
            setUnsent((before) => ({ ...before, [channel]: true }));
            if (failure instanceof SignInStepError && failure.kind === 'CANNOT_DELIVER') {
                setError(cannotReach(channel));
            } else if (failure instanceof SignInStepError && failure.kind !== 'NETWORK') {
                showFailure(failure);
            } else {
                setError(SECOND_STEP_TEXT.notSent);
            }
        } finally {
            setBusy(false);
        }
    };

    // The first way offered is email or WhatsApp: ask for that code once, straight away (or on
    // leaving support sign-in, when the form opened on it).
    useEffect(() => {
        if (support || autoSent.current) return;
        autoSent.current = true;
        if (isChannel(method)) void sendCode(method);
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [support]);

    const switchTo = (next: SecondStepMethod) => {
        setMethod(next);
        setCode('');
        setError(null);
        if (isChannel(next) && !sent[next]) void sendCode(next);
    };

    const verify = async (value: string) => {
        if (submitting.current || ended) return;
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
        if (isChannel(method) && !sent[method] && unsent[method]) {
            return SECOND_STEP_TEXT.noCodeYet;
        }
        switch (method) {
            case 'EMAIL':
                return sent.EMAIL
                    ? SECOND_STEP_TEXT.sentEmail(hints.email)
                    : SECOND_STEP_TEXT.sendingEmail(hints.email);
            case 'WHATSAPP':
                return sent.WHATSAPP
                    ? SECOND_STEP_TEXT.sentWhatsApp(hints.phone)
                    : SECOND_STEP_TEXT.sendingWhatsApp(hints.phone);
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
    const locked = busy || ended;

    if (support && supportForm) {
        return (
            <supportForm.Form
                challenge={challenge.challenge}
                stepText={SECOND_STEP_TEXT}
                onSignedIn={onSignedIn}
                onBack={onBack}
                onLeave={() => setSupport(false)}
                onSessionLimit={onSessionLimit}
                baseUrl={baseUrl}
                api={supportApi}
                className={className}
            />
        );
    }

    return (
        <section
            className={`flex w-full flex-col gap-4 ${className ?? ''}`}
            data-state="second-step"
        >
            <header className="flex flex-col gap-1">
                <h2 className="text-title text-foreground">{SECOND_STEP_TEXT.title}</h2>
                <p className="text-sm text-neutral-600" data-testid="second-step-prompt">
                    {prompt}
                </p>
            </header>

            {ended ? (
                <>
                    <p role="alert" className="text-sm text-danger-600">
                        {error}
                    </p>
                    <MyButton
                        type="button"
                        onClick={onBack}
                        buttonType="primary"
                        scale="large"
                        className="h-10 w-full px-5"
                    >
                        {SECOND_STEP_TEXT.signInAgain}
                    </MyButton>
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
                                isRecovery ? 'text-base' : 'text-center text-xl tracking-widest'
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

                    <MyButton
                        type="submit"
                        disabled={
                            locked || (isRecovery ? code.length === 0 : code.length !== CODE_LENGTH)
                        }
                        buttonType="primary"
                        scale="large"
                        className="h-10 w-full px-5"
                    >
                        {busy ? SECOND_STEP_TEXT.verifying : SECOND_STEP_TEXT.verify}
                    </MyButton>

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
                                    : sent[method]
                                      ? SECOND_STEP_TEXT.resend
                                      : SECOND_STEP_TEXT.send}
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
                        {challenge.support_sign_in === true && supportForm && (
                            <button
                                type="button"
                                className="text-start text-sm font-medium text-neutral-500 hover:underline disabled:cursor-not-allowed disabled:text-neutral-400 disabled:no-underline"
                                disabled={busy}
                                onClick={() => setSupport(true)}
                            >
                                {supportForm.title}
                            </button>
                        )}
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

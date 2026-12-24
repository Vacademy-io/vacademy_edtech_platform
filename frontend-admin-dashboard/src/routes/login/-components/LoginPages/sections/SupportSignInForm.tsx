/**
 * Support sign-in: a member of the support team meets the second step with a code sent to their
 * own work e-mail and a reason. One right code opens a pass in this browser, so the next accounts
 * need only a reason. Offered only when the server says so in the challenge.
 *
 * Plain elements and Tailwind only: the classroom phone page uses this too and has a size budget.
 */
import { useEffect, useRef, useState, type FormEvent } from 'react';
import {
    clearSupportPass,
    continueWithSupportPass,
    forgetSupport,
    getSupportRecord,
    reasonIsValid,
    REASON_MAX,
    REASON_MIN,
    sendSupportCode,
    SignInStepError,
    SUPPORT_RESEND_SECONDS,
    verifySupportCode,
    type SignInTokens,
    type SupportRecord,
} from '@/lib/auth/sign-in-step';
import type { SECOND_STEP_TEXT } from './SecondStepForm';

const SUPPORT_CODE_LENGTH = 8;

export const SUPPORT_SIGN_IN_TEXT = {
    title: 'Support sign-in',
    intro: 'For the support team only. We record who signed in, to which account, and why.',
    email: 'Your work email',
    code: 'Code',
    reason: 'Why you need this account',
    reasonHint: `At least ${REASON_MIN} characters.`,
    send: 'Send the code',
    continue: 'Continue',
    newCode: 'Get a new code',
    waiting: (label: string, seconds: number) => `${label} (${seconds}s)`,
    sent: 'If this address can use support sign-in, an 8-digit code is on its way to it.',
    pass: (time: string, left: number, accounts: number) =>
        `Your pass ends at ${time}. ${left} of ${accounts} accounts left.`,
    full: (accounts: number) =>
        `You have used all ${accounts} accounts. You can go back to one of them, or get a new code.`,
    ended: 'Your support pass has ended. Get a new code.',
    refused: "Support sign-in can't be used for this account. Use the account's own code.",
    held: "Too many wrong codes. Wait an hour, or use the account's own code.",
    details: `Check your work email and the reason (${REASON_MIN} to ${REASON_MAX} characters).`,
    ownCode: "Use the account's own code",
    forget: 'Forget support sign-in on this browser',
};

export interface SupportSignInApi {
    send: typeof sendSupportCode;
    verify: typeof verifySupportCode;
    continueWithPass: typeof continueWithSupportPass;
}

const DEFAULT_API: SupportSignInApi = {
    send: sendSupportCode,
    verify: verifySupportCode,
    continueWithPass: continueWithSupportPass,
};

export interface SupportSignInFormProps {
    /** The value of the open challenge. */
    challenge: string;
    /** The sentences the second step already uses for the same failures. */
    stepText: typeof SECOND_STEP_TEXT;
    onSignedIn: (tokens: SignInTokens) => void | Promise<void>;
    /** Back to the password sign-in, once this sign-in has ended. */
    onBack: () => void;
    /** Back to the code of the account itself. */
    onLeave: () => void;
    onSessionLimit?: (activeSessions: unknown[]) => void;
    baseUrl?: string;
    /** For tests. */
    api?: SupportSignInApi;
    className?: string;
}

const looksLikeEmail = (value: string): boolean => /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value);

const timeOfDay = (at: number): string =>
    new Intl.DateTimeFormat(undefined, { hour: 'numeric', minute: '2-digit' }).format(at);

const passHasEnded = (record: SupportRecord | null): boolean =>
    !!record?.value && record.endsAt <= Date.now();

const passIsLive = (record: SupportRecord | null): boolean =>
    !!record?.value && record.endsAt > Date.now();

const inputClass =
    'w-full rounded-lg border border-neutral-300 bg-white px-3 py-2.5 text-base text-neutral-900 outline-none focus:border-primary-500 focus:ring-1 focus:ring-primary-500 disabled:bg-neutral-50';
const mainButtonClass =
    'w-full rounded-lg bg-primary-500 px-4 py-2.5 text-sm font-semibold text-white hover:bg-primary-600 disabled:cursor-not-allowed disabled:opacity-60';
const linkClass =
    'text-start text-sm font-medium text-primary-500 hover:underline disabled:cursor-not-allowed disabled:text-neutral-400 disabled:no-underline';
const quietLinkClass =
    'text-start text-sm font-medium text-neutral-600 hover:underline disabled:cursor-not-allowed disabled:text-neutral-400 disabled:no-underline';

export function SupportSignInForm({
    challenge,
    stepText,
    onSignedIn,
    onBack,
    onLeave,
    onSessionLimit,
    baseUrl,
    api = DEFAULT_API,
    className,
}: SupportSignInFormProps) {
    const [record, setRecord] = useState(getSupportRecord);
    const [usePass, setUsePass] = useState(() => passIsLive(record));
    const [email, setEmail] = useState(record?.email ?? '');
    // The address the newest code was asked for.
    const [sentTo, setSentTo] = useState<string | null>(null);
    const [code, setCode] = useState('');
    const [reason, setReason] = useState('');
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState<string | null>(() =>
        passHasEnded(record) ? SUPPORT_SIGN_IN_TEXT.ended : null
    );
    // The sign-in cannot go on (ended, too many devices): only "sign in again" is left.
    const [ended, setEnded] = useState(false);
    const [resendIn, setResendIn] = useState(0);
    const working = useRef(false);
    const formRef = useRef<HTMLFormElement>(null);

    useEffect(() => {
        if (resendIn <= 0) return;
        const timer = setInterval(() => setResendIn((left) => Math.max(0, left - 1)), 1000);
        return () => clearInterval(timer);
    }, [resendIn > 0]); // eslint-disable-line react-hooks/exhaustive-deps

    // The field to fill in next.
    const nextField = usePass
        ? 'support-reason'
        : sentTo !== null
          ? 'support-code'
          : 'support-email';
    useEffect(() => {
        if (busy) return;
        formRef.current?.querySelector<HTMLElement>(`[name="${nextField}"]`)?.focus();
    }, [nextField, busy]);

    const end = (message: string) => {
        setEnded(true);
        setError(message);
    };

    const showFailure = (failure: unknown) => {
        const kind = failure instanceof SignInStepError ? failure.kind : 'FAILED';
        switch (kind) {
            case 'WRONG_CODE':
                setError(stepText.wrongCode);
                break;
            case 'HELD':
                setError(SUPPORT_SIGN_IN_TEXT.held);
                break;
            case 'SUPPORT_DETAILS':
                setError(SUPPORT_SIGN_IN_TEXT.details);
                break;
            case 'SUPPORT_REFUSED':
                setError(SUPPORT_SIGN_IN_TEXT.refused);
                break;
            case 'SUPPORT_PASS_ENDED':
                clearSupportPass();
                setRecord(getSupportRecord());
                setUsePass(false);
                setError(SUPPORT_SIGN_IN_TEXT.ended);
                break;
            case 'SUPPORT_PASS_FULL':
                setRecord((held) => held && { ...held, accountsLeft: 0 });
                setError(SUPPORT_SIGN_IN_TEXT.full(record?.accounts ?? 0));
                break;
            case 'TOO_SOON':
                setResendIn(
                    Math.ceil((failure as SignInStepError).retryAfter ?? SUPPORT_RESEND_SECONDS)
                );
                setError(stepText.tooSoon);
                break;
            case 'EXPIRED':
                end(stepText.expired);
                break;
            case 'SESSION_LIMIT':
                if (onSessionLimit) onSessionLimit((failure as SignInStepError).activeSessions);
                else end(stepText.sessionLimit);
                break;
            case 'METHOD_UNAVAILABLE':
                setError(stepText.sendFirst);
                break;
            case 'UNSUPPORTED_CLIENT':
                setError(stepText.unsupported);
                break;
            case 'NETWORK':
                setError(stepText.noConnection);
                break;
            default:
                setError(stepText.failed);
        }
    };

    /** One request at a time; a failure is shown. */
    const run = async (action: () => Promise<void>) => {
        if (working.current || ended) return;
        working.current = true;
        setBusy(true);
        setError(null);
        try {
            await action();
        } catch (failure) {
            showFailure(failure);
        } finally {
            working.current = false;
            setBusy(false);
        }
    };

    const send = () =>
        run(async () => {
            const address = email.trim();
            setCode('');
            const answer = await api.send(challenge, address, baseUrl);
            setSentTo(address);
            setResendIn(Math.ceil(answer.resendAfter));
        });

    const finish = () =>
        run(async () => {
            if (usePass) {
                const request = { challenge, reason: reason.trim() };
                await onSignedIn(await api.continueWithPass(request, baseUrl));
                return;
            }
            try {
                const request = { challenge, email: sentTo ?? '', code, reason: reason.trim() };
                await onSignedIn(await api.verify(request, baseUrl));
            } catch (failure) {
                // The server refuses the reason and the connection fails before the code is used.
                const kind = failure instanceof SignInStepError ? failure.kind : null;
                if (kind !== 'SUPPORT_DETAILS' && kind !== 'NETWORK') setCode('');
                throw failure;
            }
        });

    const canSend = looksLikeEmail(email.trim()) && resendIn === 0;
    const canFinish =
        reasonIsValid(reason) &&
        (usePass || (sentTo !== null && code.length === SUPPORT_CODE_LENGTH));

    const onSubmit = (event: FormEvent) => {
        event.preventDefault();
        if (usePass || sentTo !== null) {
            if (canFinish) void finish();
        } else if (canSend) {
            void send();
        }
    };

    const changeEmail = (next: string) => {
        setEmail(next);
        setSentTo(null);
        setCode('');
    };

    const forget = () => {
        forgetSupport();
        setRecord(null);
        setUsePass(false);
        changeEmail('');
        setReason('');
        setError(null);
    };

    const waiting = (label: string) =>
        resendIn > 0 ? SUPPORT_SIGN_IN_TEXT.waiting(label, resendIn) : label;

    const passFull = record !== null && record.accountsLeft <= 0;
    const passLine =
        !usePass || !record
            ? null
            : passFull
              ? SUPPORT_SIGN_IN_TEXT.full(record.accounts)
              : SUPPORT_SIGN_IN_TEXT.pass(
                    timeOfDay(record.endsAt),
                    record.accountsLeft,
                    record.accounts
                );

    return (
        <section
            className={`flex w-full flex-col gap-4 ${className ?? ''}`}
            data-state="support-sign-in"
        >
            <header className="flex flex-col gap-1">
                <h2 className="text-lg font-semibold text-neutral-900">
                    {SUPPORT_SIGN_IN_TEXT.title}
                </h2>
                <p className="text-sm text-neutral-600">{SUPPORT_SIGN_IN_TEXT.intro}</p>
            </header>

            {ended ? (
                <>
                    <p role="alert" className="text-sm text-danger-600">
                        {error}
                    </p>
                    <button type="button" onClick={onBack} className={mainButtonClass}>
                        {stepText.signInAgain}
                    </button>
                </>
            ) : (
                <form ref={formRef} onSubmit={onSubmit} noValidate className="flex flex-col gap-4">
                    {passLine && passLine !== error && (
                        <p className="text-sm text-neutral-700" data-testid="support-pass">
                            {passLine}
                        </p>
                    )}

                    {!usePass && (
                        <label className="flex flex-col gap-1.5">
                            <span className="text-sm font-medium text-neutral-700">
                                {SUPPORT_SIGN_IN_TEXT.email}
                            </span>
                            <input
                                value={email}
                                onChange={(event) => changeEmail(event.target.value)}
                                disabled={busy}
                                name="support-email"
                                type="email"
                                autoComplete="email"
                                autoCapitalize="none"
                                spellCheck={false}
                                className={inputClass}
                            />
                        </label>
                    )}

                    {!usePass && sentTo !== null && (
                        <>
                            <p role="status" className="text-sm text-neutral-700">
                                {SUPPORT_SIGN_IN_TEXT.sent}
                            </p>
                            <label className="flex flex-col gap-1.5">
                                <span className="text-sm font-medium text-neutral-700">
                                    {SUPPORT_SIGN_IN_TEXT.code}
                                </span>
                                <input
                                    value={code}
                                    onChange={(event) =>
                                        setCode(
                                            event.target.value
                                                .replace(/\D/g, '')
                                                .slice(0, SUPPORT_CODE_LENGTH)
                                        )
                                    }
                                    disabled={busy}
                                    name="support-code"
                                    type="text"
                                    inputMode="numeric"
                                    autoComplete="one-time-code"
                                    spellCheck={false}
                                    className={inputClass}
                                />
                            </label>
                        </>
                    )}

                    {(usePass || sentTo !== null) && (
                        <label className="flex flex-col gap-1.5">
                            <span className="text-sm font-medium text-neutral-700">
                                {SUPPORT_SIGN_IN_TEXT.reason}
                            </span>
                            <textarea
                                value={reason}
                                onChange={(event) => setReason(event.target.value)}
                                disabled={busy}
                                name="support-reason"
                                rows={2}
                                maxLength={REASON_MAX}
                                className={inputClass}
                            />
                            <span className="text-sm text-neutral-500">
                                {SUPPORT_SIGN_IN_TEXT.reasonHint}
                            </span>
                        </label>
                    )}

                    {error && (
                        <p role="alert" className="text-sm text-danger-600">
                            {error}
                        </p>
                    )}

                    {usePass || sentTo !== null ? (
                        <button
                            type="submit"
                            disabled={busy || !canFinish}
                            className={mainButtonClass}
                        >
                            {SUPPORT_SIGN_IN_TEXT.continue}
                        </button>
                    ) : (
                        <button
                            type="submit"
                            disabled={busy || !canSend}
                            className={mainButtonClass}
                        >
                            {waiting(SUPPORT_SIGN_IN_TEXT.send)}
                        </button>
                    )}

                    <div className="flex flex-col gap-2">
                        {(usePass || sentTo !== null) && (
                            <button
                                type="button"
                                className={linkClass}
                                disabled={busy || !canSend}
                                onClick={() => {
                                    setUsePass(false);
                                    void send();
                                }}
                            >
                                {waiting(SUPPORT_SIGN_IN_TEXT.newCode)}
                            </button>
                        )}
                        <button
                            type="button"
                            className={linkClass}
                            disabled={busy}
                            onClick={onLeave}
                        >
                            {SUPPORT_SIGN_IN_TEXT.ownCode}
                        </button>
                        {record && (
                            <button
                                type="button"
                                className={quietLinkClass}
                                disabled={busy}
                                onClick={forget}
                            >
                                {SUPPORT_SIGN_IN_TEXT.forget}
                            </button>
                        )}
                    </div>
                </form>
            )}
        </section>
    );
}

/** What the second step needs to offer support sign-in: this screen and the name of its link. */
export const SUPPORT_SIGN_IN_SCREEN = {
    Form: SupportSignInForm,
    title: SUPPORT_SIGN_IN_TEXT.title,
};

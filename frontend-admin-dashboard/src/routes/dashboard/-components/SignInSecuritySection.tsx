/**
 * "Sign-in security" in the signed-in person's own profile: authenticator app, recovery codes and
 * remembered devices for two-step sign-in. Shown only while the server has the step on (mode LOG
 * or ENFORCE) and it applies to this person; with the server off nothing here renders.
 *
 * Adding or removing the authenticator app and making new recovery codes need a fresh code
 * first (the server checks it): from the app, by email or WhatsApp, or a recovery code.
 */
import { useState, type ReactNode } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { QRCodeSVG } from 'qrcode.react';
import { toast } from 'sonner';
import { ShieldCheck } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { clearDeviceTrust, SignInStepError, type SecondStepMethod } from '@/lib/auth/sign-in-step';
import {
    confirmTotp,
    forgetAllDevices,
    forgetDevice,
    getRememberedDevices,
    getSecondStepStatus,
    makeRecoveryCodes,
    removeTotp,
    sendOwnCode,
    showSignInSecurity,
    startTotpSetup,
    type RememberedDevice,
    type SecondStepProof,
    type SecondStepStatus,
    type TotpSetup,
} from '@/lib/auth/second-step-settings';

export const SECOND_STEP_STATUS_KEY = ['second-step', 'status'] as const;
export const SECOND_STEP_DEVICES_KEY = ['second-step', 'devices'] as const;

/** The server's second-step status for the signed-in person. Shared by the staff tools. */
export function useSecondStepStatus() {
    return useQuery({
        queryKey: SECOND_STEP_STATUS_KEY,
        queryFn: getSecondStepStatus,
        retry: false,
        staleTime: 60_000,
    });
}

export const SIGN_IN_SECURITY_TEXT = {
    confirmTitle: 'Confirm it is you',
    confirmHint: 'Enter a fresh code to make this change.',
    noWay: 'There is no way to confirm this change on your account. Add an email or phone number first.',
    sendCode: 'Send code',
    sendAgain: 'Send again',
    sentEmail: (hint: string | null) =>
        hint ? `Code sent to ${hint}.` : 'Code sent to your email.',
    sentWhatsApp: (hint: string | null) =>
        hint ? `Code sent to ${hint} on WhatsApp.` : 'Code sent to your WhatsApp.',
    wrongCode: "That code didn't work. Please try again.",
    held: 'Too many wrong codes. Please wait a few minutes and try again.',
    tooSoon: 'Please wait a little before asking for another code.',
    unavailable: 'That way of getting a code is not available right now.',
    cannotDeliver:
        "We cannot send a code there. Choose another way, or ask your institute's administrator to correct your email address.",
    notSent: 'We could not send the code. Please try again.',
    failed: 'Something went wrong. Please try again.',
    methodLabel: {
        TOTP: 'Authenticator app',
        EMAIL: 'Email',
        WHATSAPP: 'WhatsApp',
        RECOVERY: 'Recovery code',
    } as Record<SecondStepMethod, string>,
};

/** A refusal from the own-settings routes, in plain words. Shared with the sign-in notice. */
export const messageOf = (failure: unknown): string => {
    const kind = failure instanceof SignInStepError ? failure.kind : 'FAILED';
    switch (kind) {
        case 'WRONG_CODE':
        case 'FRESH_CODE_REQUIRED':
            return SIGN_IN_SECURITY_TEXT.wrongCode;
        case 'HELD':
            return SIGN_IN_SECURITY_TEXT.held;
        case 'TOO_SOON':
            return SIGN_IN_SECURITY_TEXT.tooSoon;
        case 'METHOD_UNAVAILABLE':
            return SIGN_IN_SECURITY_TEXT.unavailable;
        case 'CANNOT_DELIVER':
            return SIGN_IN_SECURITY_TEXT.cannotDeliver;
        case 'NOT_SENT':
            return SIGN_IN_SECURITY_TEXT.notSent;
        default:
            return SIGN_IN_SECURITY_TEXT.failed;
    }
};

const formatWhen = (value: string | null): string => {
    if (!value) return '—';
    const date = new Date(value);
    return Number.isNaN(date.getTime())
        ? '—'
        : date.toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' });
};

const failed = (text: string) => () => toast.error(text);

const codeInputClass =
    'w-48 rounded-md border border-neutral-300 px-3 py-2 text-center text-body tracking-widest outline-none focus:border-primary-500';

function Row({ title, hint, children }: { title: string; hint: string; children?: ReactNode }) {
    return (
        <div className="flex flex-col gap-3 rounded-lg border border-neutral-200 px-4 py-3">
            <div className="flex flex-wrap items-start justify-between gap-3">
                <div className="min-w-0">
                    <div className="text-body font-semibold text-neutral-800">{title}</div>
                    <p className="text-caption text-neutral-500">{hint}</p>
                </div>
            </div>
            {children}
        </div>
    );
}

/**
 * Asks for a fresh code before a change. Offers the ways the server listed for this person; an
 * email or WhatsApp code is sent only when asked for.
 */
export function ProofForm({
    status,
    actionLabel,
    onProof,
    onCancel,
}: {
    status: SecondStepStatus;
    actionLabel: string;
    onProof: (proof: SecondStepProof) => Promise<unknown>;
    onCancel: () => void;
}) {
    const methods = status.methods;
    const [method, setMethod] = useState<SecondStepMethod | undefined>(methods[0]);
    const [code, setCode] = useState('');
    const [sentTo, setSentTo] = useState<SecondStepMethod | null>(null);
    const [error, setError] = useState<string | null>(null);

    const send = useMutation({
        mutationFn: (channel: 'EMAIL' | 'WHATSAPP') =>
            sendOwnCode(channel, getCurrentInstituteId() ?? null),
        onSuccess: (_answer, channel) => {
            setSentTo(channel);
            setError(null);
        },
        onError: (failure) => setError(messageOf(failure)),
    });
    const submit = useMutation({
        mutationFn: () => onProof({ method: method as SecondStepMethod, code: code.trim() }),
        onError: (failure) => {
            setCode('');
            setError(messageOf(failure));
        },
    });

    if (!method) {
        return (
            <div className="flex flex-col gap-2">
                <p className="text-caption text-neutral-600">{SIGN_IN_SECURITY_TEXT.noWay}</p>
                <div>
                    <MyButton buttonType="secondary" scale="small" onClick={onCancel}>
                        Cancel
                    </MyButton>
                </div>
            </div>
        );
    }

    const isChannel = method === 'EMAIL' || method === 'WHATSAPP';
    const isRecovery = method === 'RECOVERY';
    const ready = isRecovery ? code.trim().length > 0 : code.length === 6;
    const busy = send.isPending || submit.isPending;

    return (
        <div className="flex flex-col gap-3" data-section="second-step-proof">
            <div>
                <div className="text-caption font-semibold text-neutral-700">
                    {SIGN_IN_SECURITY_TEXT.confirmTitle}
                </div>
                <p className="text-caption text-neutral-500">{SIGN_IN_SECURITY_TEXT.confirmHint}</p>
            </div>
            {methods.length > 1 && (
                <div className="flex flex-wrap gap-2" role="radiogroup">
                    {methods.map((option) => (
                        <label
                            key={option}
                            className="flex items-center gap-1 text-caption text-neutral-700"
                        >
                            <input
                                type="radio"
                                name="second-step-proof-method"
                                checked={method === option}
                                onChange={() => {
                                    setMethod(option);
                                    setCode('');
                                    setError(null);
                                }}
                                className="accent-primary-500"
                            />
                            {SIGN_IN_SECURITY_TEXT.methodLabel[option]}
                        </label>
                    ))}
                </div>
            )}
            {isChannel && (
                <div className="flex flex-wrap items-center gap-2">
                    <MyButton
                        buttonType="secondary"
                        scale="small"
                        disable={busy}
                        onClick={() => send.mutate(method)}
                    >
                        {sentTo === method
                            ? SIGN_IN_SECURITY_TEXT.sendAgain
                            : SIGN_IN_SECURITY_TEXT.sendCode}
                    </MyButton>
                    {sentTo === method && (
                        <span className="text-caption text-neutral-500">
                            {method === 'EMAIL'
                                ? SIGN_IN_SECURITY_TEXT.sentEmail(status.email_hint)
                                : SIGN_IN_SECURITY_TEXT.sentWhatsApp(status.phone_hint)}
                        </span>
                    )}
                </div>
            )}
            <label className="flex flex-col gap-1 text-caption text-neutral-600">
                {isRecovery ? 'Recovery code' : 'Code'}
                <input
                    value={code}
                    onChange={(event) =>
                        setCode(
                            isRecovery
                                ? event.target.value.slice(0, 32)
                                : event.target.value.replace(/\D/g, '').slice(0, 6)
                        )
                    }
                    inputMode={isRecovery ? 'text' : 'numeric'}
                    autoComplete="one-time-code"
                    className={codeInputClass}
                />
            </label>
            {error && (
                <p role="alert" className="text-caption text-danger-600">
                    {error}
                </p>
            )}
            <div className="flex gap-2">
                <MyButton
                    buttonType="primary"
                    scale="small"
                    disable={!ready || busy}
                    onClick={() => submit.mutate()}
                >
                    {actionLabel}
                </MyButton>
                <MyButton buttonType="secondary" scale="small" onClick={onCancel}>
                    Cancel
                </MyButton>
            </div>
        </div>
    );
}

function ShowCodes({ codes, onDone }: { codes: string[]; onDone: () => void }) {
    const text = codes.join('\n');
    const copy = async () => {
        try {
            await navigator.clipboard.writeText(text);
            toast.success('Codes copied');
        } catch {
            toast.error('Could not copy. Please write them down.');
        }
    };
    const download = () => {
        const url = URL.createObjectURL(new Blob([`${text}\n`], { type: 'text/plain' }));
        const link = document.createElement('a');
        link.href = url;
        link.download = 'recovery-codes.txt';
        link.click();
        URL.revokeObjectURL(url);
    };
    return (
        <div className="flex flex-col gap-3">
            <p className="text-caption font-semibold text-warning-700">
                Save these recovery codes now. You won&apos;t see them again.
            </p>
            <ul className="grid grid-cols-2 gap-1 rounded-md bg-neutral-50 p-3 font-mono text-body text-neutral-800">
                {codes.map((item) => (
                    <li key={item}>{item}</li>
                ))}
            </ul>
            <div className="flex flex-wrap gap-2">
                <MyButton buttonType="secondary" scale="small" onClick={() => void copy()}>
                    Copy
                </MyButton>
                <MyButton buttonType="secondary" scale="small" onClick={download}>
                    Download
                </MyButton>
                <MyButton buttonType="primary" scale="small" onClick={onDone}>
                    I saved them
                </MyButton>
            </div>
        </div>
    );
}

function AuthenticatorApp({
    status,
    onCodes,
}: {
    status: SecondStepStatus;
    onCodes: (codes: string[]) => void;
}) {
    const queryClient = useQueryClient();
    const enabled = status.totp_enabled;
    const [stage, setStage] = useState<'idle' | 'proof' | 'scan'>('idle');
    const [setup, setSetup] = useState<TotpSetup | null>(null);
    const [code, setCode] = useState('');
    const refresh = () => queryClient.invalidateQueries({ queryKey: SECOND_STEP_STATUS_KEY });
    const reset = () => {
        setStage('idle');
        setSetup(null);
        setCode('');
    };

    const confirm = useMutation({
        mutationFn: () => confirmTotp(code),
        onSuccess: (answer) => {
            reset();
            toast.success('Authenticator app is on');
            if (answer.recovery_codes?.length) onCodes(answer.recovery_codes);
            void refresh();
        },
        onError: (failure) => {
            setCode('');
            if (failure instanceof SignInStepError && failure.kind === 'METHOD_UNAVAILABLE') {
                // The set-up timed out (10 minutes): start again.
                reset();
                toast.error('The set-up timed out. Please start again.');
                return;
            }
            toast.error(
                failure instanceof SignInStepError && failure.kind === 'WRONG_CODE'
                    ? "That code didn't work. Check the time on your phone and try again."
                    : messageOf(failure)
            );
        },
    });

    return (
        <Row
            title={enabled ? 'Authenticator app: on' : 'Authenticator app'}
            hint={
                enabled
                    ? 'You can sign in with a code from your app.'
                    : 'Get sign-in codes from an app such as Google Authenticator, without waiting for email.'
            }
        >
            {stage === 'idle' && (
                <div>
                    <MyButton
                        buttonType="secondary"
                        scale="small"
                        onClick={() => setStage('proof')}
                    >
                        {enabled ? 'Remove' : 'Set up'}
                    </MyButton>
                </div>
            )}
            {stage === 'proof' && (
                <ProofForm
                    status={status}
                    actionLabel={enabled ? 'Remove the app' : 'Continue'}
                    onCancel={reset}
                    onProof={async (proof) => {
                        if (enabled) {
                            await removeTotp(proof);
                            reset();
                            toast.success('Authenticator app removed');
                            void refresh();
                            return;
                        }
                        setSetup(await startTotpSetup(proof));
                        setCode('');
                        setStage('scan');
                    }}
                />
            )}
            {stage === 'scan' && setup && (
                <div className="flex flex-col gap-3">
                    <p className="text-caption text-neutral-600">
                        1. Scan this with your authenticator app.
                    </p>
                    <div className="self-start rounded-md border border-neutral-200 bg-white p-2">
                        <QRCodeSVG value={setup.otpauth_uri} size={160} />
                    </div>
                    <p className="text-caption text-neutral-600">
                        Can&apos;t scan? Type this key:{' '}
                        <code className="break-all rounded bg-neutral-100 px-1 font-mono text-neutral-800">
                            {setup.secret}
                        </code>
                    </p>
                    <label className="flex flex-col gap-1 text-caption text-neutral-600">
                        2. Enter the 6-digit code it shows.
                        <input
                            value={code}
                            onChange={(event) =>
                                setCode(event.target.value.replace(/\D/g, '').slice(0, 6))
                            }
                            inputMode="numeric"
                            autoComplete="one-time-code"
                            className={codeInputClass}
                        />
                    </label>
                    <div className="flex gap-2">
                        <MyButton
                            buttonType="primary"
                            scale="small"
                            disable={code.length !== 6 || confirm.isPending}
                            onClick={() => confirm.mutate()}
                        >
                            Turn on
                        </MyButton>
                        <MyButton buttonType="secondary" scale="small" onClick={reset}>
                            Cancel
                        </MyButton>
                    </div>
                </div>
            )}
        </Row>
    );
}

function RecoveryCodes({
    status,
    onCodes,
}: {
    status: SecondStepStatus;
    onCodes: (codes: string[]) => void;
}) {
    const queryClient = useQueryClient();
    const [asking, setAsking] = useState(false);
    const left = status.recovery_codes_left;

    return (
        <Row
            title="Recovery codes"
            hint={
                left > 0
                    ? `${left} unused. Each code works once, if you can't get a sign-in code.`
                    : "Use one when you can't get a sign-in code. Each works once."
            }
        >
            {asking ? (
                <ProofForm
                    status={status}
                    actionLabel={left > 0 ? 'Make new codes' : 'Make codes'}
                    onCancel={() => setAsking(false)}
                    onProof={async (proof) => {
                        const codes = await makeRecoveryCodes(proof);
                        setAsking(false);
                        onCodes(codes);
                        void queryClient.invalidateQueries({ queryKey: SECOND_STEP_STATUS_KEY });
                    }}
                />
            ) : (
                <div className="flex flex-col gap-2">
                    {left > 0 && (
                        <p className="text-caption text-neutral-500">
                            Making new codes stops the old ones working.
                        </p>
                    )}
                    <div>
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => setAsking(true)}
                        >
                            {left > 0 ? 'Make new codes' : 'Make codes'}
                        </MyButton>
                    </div>
                </div>
            )}
        </Row>
    );
}

function RememberedDevices({ count }: { count: number }) {
    const queryClient = useQueryClient();
    const devices = useQuery({
        queryKey: SECOND_STEP_DEVICES_KEY,
        queryFn: getRememberedDevices,
        retry: false,
        staleTime: 60_000,
    });
    const refresh = () => {
        void queryClient.invalidateQueries({ queryKey: SECOND_STEP_DEVICES_KEY });
        void queryClient.invalidateQueries({ queryKey: SECOND_STEP_STATUS_KEY });
    };

    const removeOne = useMutation({
        mutationFn: forgetDevice,
        onSuccess: refresh,
        onError: failed('Could not remove the device. Please try again.'),
    });
    const removeAll = useMutation({
        mutationFn: forgetAllDevices,
        onSuccess: () => {
            clearDeviceTrust();
            toast.success('All devices removed');
            refresh();
        },
        onError: failed('Could not remove the devices. Please try again.'),
    });

    const list: RememberedDevice[] = devices.data ?? [];

    return (
        <Row
            title="Remembered devices"
            hint="These devices skip the code for 30 days. Remove any you don't recognise."
        >
            {devices.isLoading && count > 0 ? (
                <p className="text-caption text-neutral-500">Loading…</p>
            ) : list.length === 0 ? (
                <p className="text-caption text-neutral-500">No remembered devices.</p>
            ) : (
                <>
                    <ul className="flex flex-col divide-y divide-neutral-100">
                        {list.map((device) => (
                            <li
                                key={device.id}
                                className="flex items-center justify-between gap-3 py-2"
                            >
                                <div className="min-w-0">
                                    <div className="truncate text-body text-neutral-800">
                                        {device.label || 'Unknown device'}
                                    </div>
                                    <div className="text-caption text-neutral-500">
                                        Last used {formatWhen(device.last_used_at)} · until{' '}
                                        {formatWhen(device.expires_at)}
                                    </div>
                                </div>
                                <MyButton
                                    buttonType="secondary"
                                    scale="small"
                                    disable={removeOne.isPending}
                                    onClick={() => removeOne.mutate(device.id)}
                                >
                                    Remove
                                </MyButton>
                            </li>
                        ))}
                    </ul>
                    <div>
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            disable={removeAll.isPending}
                            onClick={() => {
                                if (window.confirm('Remove all remembered devices?')) {
                                    removeAll.mutate();
                                }
                            }}
                        >
                            Remove all
                        </MyButton>
                    </div>
                </>
            )}
        </Row>
    );
}

/** The panel body, for a status the server says to show. */
export function SignInSecurityPanel({ status }: { status: SecondStepStatus }) {
    const [codes, setCodes] = useState<string[] | null>(null);
    return (
        <section
            className="flex flex-col gap-4 rounded-lg border border-neutral-200 bg-white p-4"
            data-section="sign-in-security"
        >
            <h3 className="flex items-center gap-2 text-subtitle font-semibold text-neutral-700">
                <ShieldCheck className="size-5 text-primary-500" />
                Sign-in security
            </h3>
            {codes && <ShowCodes codes={codes} onDone={() => setCodes(null)} />}
            <AuthenticatorApp status={status} onCodes={setCodes} />
            <RecoveryCodes status={status} onCodes={setCodes} />
            <RememberedDevices count={status.remembered_devices} />
        </section>
    );
}

export function SignInSecuritySection() {
    const status = useSecondStepStatus();
    // Server off (or not reachable, or not staff): show nothing.
    if (!showSignInSecurity(status.data)) return null;
    return <SignInSecurityPanel status={status.data as SecondStepStatus} />;
}

export default SignInSecuritySection;

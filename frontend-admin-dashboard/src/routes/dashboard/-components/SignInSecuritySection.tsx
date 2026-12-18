/**
 * "Sign-in security" in the signed-in person's own profile: authenticator app, recovery codes and
 * remembered devices for two-step sign-in. Hidden when the server does not offer it.
 */
import { useState, type ReactNode } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { QRCodeSVG } from 'qrcode.react';
import { toast } from 'sonner';
import { ShieldCheck } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { clearDeviceTrust } from '@/lib/auth/sign-in-step';
import {
    confirmTotp,
    forgetAllDevices,
    forgetDevice,
    getSecondStepStatus,
    makeRecoveryCodes,
    removeTotp,
    startTotpSetup,
    type RememberedDevice,
    type TotpSetup,
} from '@/lib/auth/second-step-settings';

export const SECOND_STEP_STATUS_KEY = ['second-step', 'status'] as const;

const formatWhen = (value: string | null): string => {
    if (!value) return '—';
    const date = new Date(value);
    return Number.isNaN(date.getTime())
        ? '—'
        : date.toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' });
};

const failed = (text: string) => () => toast.error(text);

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

function AuthenticatorApp({ enrolled }: { enrolled: boolean }) {
    const queryClient = useQueryClient();
    const [setup, setSetup] = useState<TotpSetup | null>(null);
    const [code, setCode] = useState('');
    const refresh = () => queryClient.invalidateQueries({ queryKey: SECOND_STEP_STATUS_KEY });

    const start = useMutation({
        mutationFn: startTotpSetup,
        onSuccess: (data) => {
            setSetup(data);
            setCode('');
        },
        onError: failed('Could not start the set-up. Please try again.'),
    });
    const confirm = useMutation({
        mutationFn: () => confirmTotp(code),
        onSuccess: () => {
            setSetup(null);
            setCode('');
            toast.success('Authenticator app is on');
            void refresh();
        },
        onError: failed("That code didn't work. Check the time on your phone and try again."),
    });
    const remove = useMutation({
        mutationFn: removeTotp,
        onSuccess: () => {
            toast.success('Authenticator app removed');
            void refresh();
        },
        onError: failed('Could not remove it. Please try again.'),
    });

    return (
        <Row
            title={enrolled ? 'Authenticator app: on' : 'Authenticator app'}
            hint={
                enrolled
                    ? 'You can sign in with a code from your app.'
                    : 'Get sign-in codes from an app such as Google Authenticator, without waiting for email.'
            }
        >
            {!setup && (
                <div>
                    {enrolled ? (
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            disable={remove.isPending}
                            onClick={() => {
                                if (window.confirm('Remove the authenticator app?'))
                                    remove.mutate();
                            }}
                        >
                            Remove
                        </MyButton>
                    ) : (
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            disable={start.isPending}
                            onClick={() => start.mutate()}
                        >
                            Set up
                        </MyButton>
                    )}
                </div>
            )}
            {setup && (
                <div className="flex flex-col gap-3">
                    <p className="text-caption text-neutral-600">
                        1. Scan this with your authenticator app.
                    </p>
                    <div className="self-start rounded-md border border-neutral-200 bg-white p-2">
                        <QRCodeSVG value={setup.otpauth_url} size={160} />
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
                            className="w-40 rounded-md border border-neutral-300 px-3 py-2 text-center text-body tracking-widest outline-none focus:border-primary-500"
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
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => setSetup(null)}
                        >
                            Cancel
                        </MyButton>
                    </div>
                </div>
            )}
        </Row>
    );
}

function RecoveryCodes({ left }: { left: number }) {
    const queryClient = useQueryClient();
    const [codes, setCodes] = useState<string[] | null>(null);

    const make = useMutation({
        mutationFn: makeRecoveryCodes,
        onSuccess: (list) => {
            setCodes(list);
            void queryClient.invalidateQueries({ queryKey: SECOND_STEP_STATUS_KEY });
        },
        onError: failed('Could not make new codes. Please try again.'),
    });

    const text = (codes ?? []).join('\n');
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
        <Row
            title="Recovery codes"
            hint={
                left > 0
                    ? `${left} unused. Each code works once, if you can't get a sign-in code.`
                    : "Use one when you can't get a sign-in code. Each works once."
            }
        >
            {codes ? (
                <div className="flex flex-col gap-3">
                    <p className="text-caption font-semibold text-warning-700">
                        Save these now. You won&apos;t see them again.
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
                        <MyButton buttonType="primary" scale="small" onClick={() => setCodes(null)}>
                            I saved them
                        </MyButton>
                    </div>
                </div>
            ) : (
                <div>
                    <MyButton
                        buttonType="secondary"
                        scale="small"
                        disable={make.isPending}
                        onClick={() => {
                            if (
                                left === 0 ||
                                window.confirm('Make new codes? Your old codes will stop working.')
                            ) {
                                make.mutate();
                            }
                        }}
                    >
                        {left > 0 ? 'Make new codes' : 'Make codes'}
                    </MyButton>
                </div>
            )}
        </Row>
    );
}

function RememberedDevices({ devices }: { devices: RememberedDevice[] }) {
    const queryClient = useQueryClient();
    const refresh = () => queryClient.invalidateQueries({ queryKey: SECOND_STEP_STATUS_KEY });

    const removeOne = useMutation({
        mutationFn: forgetDevice,
        onSuccess: () => void refresh(),
        onError: failed('Could not remove the device. Please try again.'),
    });
    const removeAll = useMutation({
        mutationFn: forgetAllDevices,
        onSuccess: () => {
            clearDeviceTrust();
            toast.success('All devices removed');
            void refresh();
        },
        onError: failed('Could not remove the devices. Please try again.'),
    });

    return (
        <Row
            title="Remembered devices"
            hint="These devices skip the code for 30 days. Remove any you don't recognise."
        >
            {devices.length === 0 ? (
                <p className="text-caption text-neutral-500">No remembered devices.</p>
            ) : (
                <>
                    <ul className="flex flex-col divide-y divide-neutral-100">
                        {devices.map((device) => (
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

export function SignInSecuritySection() {
    const status = useQuery({
        queryKey: SECOND_STEP_STATUS_KEY,
        queryFn: getSecondStepStatus,
        retry: false,
        staleTime: 60_000,
    });

    // Not offered by this server (or not reachable): show nothing.
    if (!status.data) return null;

    return (
        <section
            className="flex flex-col gap-4 rounded-lg border border-neutral-200 bg-white p-4"
            data-section="sign-in-security"
        >
            <h3 className="flex items-center gap-2 text-subtitle font-semibold text-neutral-700">
                <ShieldCheck className="size-5 text-primary-500" />
                Sign-in security
            </h3>
            <AuthenticatorApp enrolled={status.data.totp_enrolled} />
            <RecoveryCodes left={status.data.recovery_codes_left} />
            <RememberedDevices devices={status.data.devices} />
        </section>
    );
}

export default SignInSecuritySection;

import { useEffect, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { isAxiosError } from 'axios';
import { EnvelopeSimple, PlayCircle, SignOut } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { TrainingViewer } from '@/components/assist-dock/TrainingViewer';
import { TrainingPublicContext } from '@/components/assist-dock/training/public-context';
import {
    readTrainingPass,
    requestTrainingCode,
    saveTrainingPass,
    trainingErrorMessage,
    usePublicTrainingVideos,
    verifyTrainingCode,
    type TrainingPass,
} from '@/services/training-videos';

const RESEND_SECONDS = 30;
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/;

/**
 * The shareable training library: email → 6-digit code → every training video, full page.
 * The verified pass is kept for 30 days on this device, so a returning visitor goes straight in.
 */
export function PublicTrainingPage() {
    const [pass, setPass] = useState<TrainingPass | null>(() => readTrainingPass());
    const videos = usePublicTrainingVideos(pass?.token ?? null);

    // A pass the server no longer accepts (expired or key changed): ask for the email again.
    useEffect(() => {
        if (isAxiosError(videos.error) && videos.error.response?.status === 401) {
            saveTrainingPass(null);
            setPass(null);
        }
    }, [videos.error]);

    const signOut = () => {
        saveTrainingPass(null);
        setPass(null);
    };

    if (!pass) {
        return (
            <EmailCodeGate
                onVerified={(p) => {
                    saveTrainingPass(p);
                    setPass(p);
                }}
            />
        );
    }

    return (
        // Public: admin-only extras (the short-link share button) hide themselves.
        <TrainingPublicContext.Provider value={true}>
            <TrainingViewer
                open
                variant="page"
                onClose={() => undefined}
                source={videos}
                headerEnd={<SignedInAs email={pass.email} onSignOut={signOut} />}
            />
        </TrainingPublicContext.Provider>
    );
}

function SignedInAs({ email, onSignOut }: { email: string; onSignOut: () => void }) {
    const { t } = useTranslation('trainingViewer');
    return (
        <div className="flex min-w-0 items-center gap-2">
            <span className="hidden max-w-48 truncate text-caption text-neutral-500 sm:inline">
                {email}
            </span>
            <MyButton
                buttonType="text"
                layoutVariant="icon"
                scale="large"
                aria-label={t('gate.signOut')}
                title={t('gate.signOut')}
                onClick={onSignOut}
                className="text-neutral-500"
            >
                <SignOut size={20} />
            </MyButton>
        </div>
    );
}

function EmailCodeGate({ onVerified }: { onVerified: (pass: TrainingPass) => void }) {
    const { t } = useTranslation('trainingViewer');
    const [step, setStep] = useState<'email' | 'code'>('email');
    const [email, setEmail] = useState('');
    const [code, setCode] = useState('');
    const [error, setError] = useState<string | null>(null);
    const [busy, setBusy] = useState(false);
    const [resendIn, setResendIn] = useState(0);

    useEffect(() => {
        if (resendIn <= 0) return;
        const timer = setTimeout(() => setResendIn((s) => s - 1), 1000);
        return () => clearTimeout(timer);
    }, [resendIn]);

    const sendCode = async () => {
        const clean = email.trim().toLowerCase();
        if (!EMAIL_RE.test(clean)) {
            setError(t('gate.invalidEmail'));
            return;
        }
        setBusy(true);
        setError(null);
        try {
            await requestTrainingCode(clean);
            setEmail(clean);
            setCode('');
            setStep('code');
            setResendIn(RESEND_SECONDS);
        } catch (e) {
            setError(trainingErrorMessage(e, t('gate.sendFailed')));
        } finally {
            setBusy(false);
        }
    };

    const checkCode = async () => {
        const clean = code.replace(/\D/g, '');
        if (clean.length !== 6) {
            setError(t('gate.invalidCode'));
            return;
        }
        setBusy(true);
        setError(null);
        try {
            onVerified(await verifyTrainingCode(email, clean));
        } catch (e) {
            setError(trainingErrorMessage(e, t('gate.verifyFailed')));
            setBusy(false);
        }
    };

    const onSubmit = (event: FormEvent) => {
        event.preventDefault();
        if (busy) return;
        void (step === 'email' ? sendCode() : checkCode());
    };

    return (
        <div className="flex min-h-dvh w-full items-center justify-center bg-muted/40 p-4">
            <div className="w-full max-w-md rounded-lg border border-border bg-card p-6 shadow-sm sm:p-8">
                <div className="mb-6 flex flex-col items-center gap-3 text-center">
                    <span className="flex size-12 items-center justify-center rounded-full bg-primary-50">
                        <PlayCircle size={28} weight="fill" className="text-primary-500" />
                    </span>
                    <h1 className="text-h3 font-semibold text-foreground">{t('gate.title')}</h1>
                    <p className="text-body text-neutral-500">
                        {step === 'email' ? t('gate.subtitle') : t('gate.codeSent', { email })}
                    </p>
                </div>

                <form onSubmit={onSubmit} className="flex flex-col gap-4" noValidate>
                    {step === 'email' ? (
                        <MyInput
                            label={t('gate.emailLabel')}
                            inputType="email"
                            input={email}
                            inputPlaceholder={t('gate.emailPlaceholder')}
                            onChangeFunction={(e) => {
                                setEmail(e.target.value);
                                setError(null);
                            }}
                            autoComplete="email"
                            size="large"
                            className="w-full sm:w-full"
                            error={error}
                            autoFocus
                        />
                    ) : (
                        <MyInput
                            label={t('gate.codeLabel')}
                            inputType="text"
                            input={code}
                            inputPlaceholder="000000"
                            onChangeFunction={(e) => {
                                setCode(e.target.value.replace(/\D/g, '').slice(0, 6));
                                setError(null);
                            }}
                            autoComplete="one-time-code"
                            inputMode="numeric"
                            size="large"
                            className="w-full text-center tracking-widest sm:w-full"
                            error={error}
                            autoFocus
                        />
                    )}

                    <MyButton
                        type="submit"
                        buttonType="primary"
                        scale="large"
                        disable={busy}
                        className="w-full"
                    >
                        {step === 'email' ? (
                            <>
                                <EnvelopeSimple size={18} />
                                {busy ? t('gate.sending') : t('gate.sendCode')}
                            </>
                        ) : busy ? (
                            t('gate.verifying')
                        ) : (
                            t('gate.verify')
                        )}
                    </MyButton>

                    {step === 'code' ? (
                        <div className="flex items-center justify-between gap-2">
                            <MyButton
                                type="button"
                                buttonType="text"
                                scale="small"
                                onClick={() => {
                                    setStep('email');
                                    setError(null);
                                }}
                            >
                                {t('gate.changeEmail')}
                            </MyButton>
                            <MyButton
                                type="button"
                                buttonType="text"
                                scale="small"
                                disable={busy || resendIn > 0}
                                onClick={() => void sendCode()}
                            >
                                {resendIn > 0
                                    ? t('gate.resendIn', { seconds: resendIn })
                                    : t('gate.resend')}
                            </MyButton>
                        </div>
                    ) : null}
                </form>
            </div>
        </div>
    );
}

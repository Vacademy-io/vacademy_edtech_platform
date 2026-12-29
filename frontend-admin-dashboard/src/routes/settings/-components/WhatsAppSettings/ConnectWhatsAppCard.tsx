import { useEffect, useRef, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { FacebookLogo } from '@phosphor-icons/react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import { StatusChip } from '@/components/design-system/status-chips';
import {
    completeWhatsAppConnect,
    completeWhatsAppConnectWithPin,
    disconnectWhatsApp,
    getWhatsAppConnectHealth,
    whatsAppConnectStatusKey,
    type WhatsAppConnectResult,
    type WhatsAppConnectStatus,
} from '@/services/whatsapp-connect-service';
import { loadFacebookSdk, openEmbeddedSignup } from './embedded-signup';

const PIN_PATTERN = /^\d{6}$/;

type Sdk = Awaited<ReturnType<typeof loadFacebookSdk>>;

const serverMessage = (error: unknown): string | undefined =>
    (error as { response?: { data?: { ex?: string } } })?.response?.data?.ex;

interface Props {
    status: WhatsAppConnectStatus;
    /** The provider list on the page shows the same number. */
    onChanged: () => Promise<void> | void;
}

/** Shown only while the server offers it, or once a number is connected this way. */
export function ConnectWhatsAppCard({ status, onChanged }: Props) {
    if (status.connection) return <ConnectedNumber status={status} onChanged={onChanged} />;
    if (status.available) return <ConnectNumber status={status} onChanged={onChanged} />;
    return null;
}

function ConnectNumber({ status, onChanged }: Props) {
    const { t } = useTranslation('settingsWhatsApp');
    const queryClient = useQueryClient();
    const [sdk, setSdk] = useState<Sdk | null>(null);
    const [sdkFailed, setSdkFailed] = useState(false);
    const [attempt, setAttempt] = useState(0);
    const [busy, setBusy] = useState(false);
    const [windowOpen, setWindowOpen] = useState(false);
    const clicks = useRef(0);
    const [problem, setProblem] = useState<string | null>(null);
    const [pinSession, setPinSession] = useState<string | null>(null);
    const [pin, setPin] = useState('');

    const origins = status.origins ?? [];
    const originAllowed = origins.includes(window.location.origin);
    const appId = status.app_id;

    // Loaded ahead of the click: the window has to open in the click itself.
    useEffect(() => {
        if (!originAllowed || !appId) return;
        let active = true;
        setSdkFailed(false);
        loadFacebookSdk(appId)
            .then((loaded) => active && setSdk(() => loaded))
            .catch(() => active && setSdkFailed(true));
        return () => {
            active = false;
        };
    }, [appId, originAllowed, attempt]);

    const settle = async (request: () => Promise<WhatsAppConnectResult>) => {
        setBusy(true);
        setProblem(null);
        try {
            const result = await request();
            if (result.state === 'PIN_NEEDED' && result.session_id) {
                if (pinSession) setProblem(t('connect.pin.wrong'));
                setPinSession(result.session_id);
                setPin('');
                return;
            }
            toast.success(t('connect.connectedToast'));
            await queryClient.invalidateQueries({ queryKey: whatsAppConnectStatusKey() });
            await onChanged();
        } catch (error) {
            setProblem(serverMessage(error) || t('connect.failed'));
        } finally {
            setBusy(false);
        }
    };

    const start = (phoneApp: boolean) => {
        if (!sdk || !status.config_id) return;
        setProblem(null);
        setPinSession(null);
        setBusy(true);
        setWindowOpen(true);
        const click = ++clicks.current;
        openEmbeddedSignup(sdk, status.config_id, phoneApp).then((outcome) => {
            // Given up on with "Try again": only a finished sign-up still counts.
            if (click !== clicks.current && outcome.kind !== 'granted') return;
            setWindowOpen(false);
            if (outcome.kind === 'granted') {
                void settle(() =>
                    completeWhatsAppConnect({
                        code: outcome.code,
                        account_id: outcome.accountId,
                        phone_number_id: outcome.phoneNumberId,
                        on_phone_app: outcome.onPhoneApp,
                        wants_phone_app: phoneApp,
                    })
                );
                return;
            }
            setBusy(false);
            setProblem(
                outcome.kind === 'failed'
                    ? outcome.message || t('connect.failed')
                    : t('connect.cancelled')
            );
        });
    };

    // Facebook never answers when the browser blocked its window.
    const giveUpOnWindow = () => {
        clicks.current++;
        setWindowOpen(false);
        setBusy(false);
    };

    const sendPin = () => {
        if (!pinSession || !PIN_PATTERN.test(pin)) {
            setProblem(t('connect.pin.invalid'));
            return;
        }
        void settle(() => completeWhatsAppConnectWithPin({ session_id: pinSession, pin }));
    };

    return (
        <Card className="rounded-lg">
            <CardHeader>
                <CardTitle className="text-base">{t('connect.title')}</CardTitle>
                <CardDescription>{t('connect.description')}</CardDescription>
            </CardHeader>
            <CardContent className="space-y-4">
                <ul className="list-disc space-y-1 ps-5 text-sm text-muted-foreground">
                    <li>{t('connect.needs.facebook')}</li>
                    <li>{t('connect.needs.payment')}</li>
                </ul>

                {problem && (
                    <Alert variant="destructive">
                        <AlertDescription>{problem}</AlertDescription>
                    </Alert>
                )}

                {!originAllowed && (
                    <p className="text-sm text-muted-foreground">
                        {t('connect.otherAddress', { address: origins[0] ?? '' })}
                    </p>
                )}

                {originAllowed && sdkFailed && (
                    <div className="flex flex-wrap items-center gap-3">
                        <p className="text-sm text-danger-600">{t('connect.scriptBlocked')}</p>
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => setAttempt((n) => n + 1)}
                        >
                            {t('connect.retry')}
                        </MyButton>
                    </div>
                )}

                {originAllowed && !sdkFailed && !pinSession && (
                    <div className="grid gap-4 md:grid-cols-2">
                        <NumberChoice
                            title={t('connect.phoneApp.title')}
                            description={t('connect.phoneApp.description')}
                            warning={t('connect.phoneApp.warning')}
                            button={busy ? t('connect.connecting') : t('connect.phoneApp.button')}
                            disabled={!sdk || busy}
                            onClick={() => start(true)}
                        />
                        <NumberChoice
                            title={t('connect.newNumber.title')}
                            description={t('connect.newNumber.description')}
                            button={busy ? t('connect.connecting') : t('connect.newNumber.button')}
                            disabled={!sdk || busy}
                            onClick={() => start(false)}
                        />
                    </div>
                )}

                {windowOpen && (
                    <div className="flex flex-wrap items-center gap-3">
                        <p className="text-sm text-muted-foreground">{t('connect.windowHint')}</p>
                        <MyButton buttonType="secondary" scale="small" onClick={giveUpOnWindow}>
                            {t('connect.retry')}
                        </MyButton>
                    </div>
                )}

                {pinSession && (
                    <div className="space-y-2">
                        <p className="text-sm font-medium">{t('connect.pin.title')}</p>
                        <p className="text-xs text-muted-foreground">
                            {t('connect.pin.description')}
                        </p>
                        <div className="flex flex-col gap-2 sm:flex-row sm:items-start">
                            <MyInput
                                inputType="text"
                                input={pin}
                                inputPlaceholder={t('connect.pin.placeholder')}
                                onChangeFunction={(e) =>
                                    setPin(e.target.value.replace(/\D/g, '').slice(0, 6))
                                }
                                size="medium"
                            />
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                onClick={sendPin}
                                disable={busy}
                            >
                                {busy ? t('connect.connecting') : t('connect.pin.submit')}
                            </MyButton>
                        </div>
                    </div>
                )}
            </CardContent>
        </Card>
    );
}

interface NumberChoiceProps {
    title: string;
    description: string;
    warning?: string;
    button: string;
    disabled: boolean;
    onClick: () => void;
}

function NumberChoice({
    title,
    description,
    warning,
    button,
    disabled,
    onClick,
}: NumberChoiceProps) {
    return (
        <div className="flex flex-col items-start gap-3 rounded-lg border p-4">
            <p className="text-sm font-medium">{title}</p>
            <p className="text-sm text-muted-foreground">{description}</p>
            {warning && <p className="text-sm text-warning-700">{warning}</p>}
            <div className="mt-auto">
                <MyButton
                    buttonType="secondary"
                    scale="medium"
                    onClick={onClick}
                    disable={disabled}
                >
                    <FacebookLogo className="size-4" />
                    {button}
                </MyButton>
            </div>
        </div>
    );
}

function ConnectedNumber({ status, onChanged }: Props) {
    const { t } = useTranslation('settingsWhatsApp');
    const queryClient = useQueryClient();
    const [confirming, setConfirming] = useState(false);
    const [busy, setBusy] = useState(false);
    const healthQuery = useQuery({
        queryKey: ['whatsapp-connect-health', ...whatsAppConnectStatusKey()],
        queryFn: getWhatsAppConnectHealth,
        retry: false,
    });
    const connection = status.connection;
    const health = healthQuery.data;

    const disconnect = async () => {
        setBusy(true);
        try {
            await disconnectWhatsApp();
            setConfirming(false);
            toast.success(t('connect.disconnectedToast'));
            await queryClient.invalidateQueries({ queryKey: whatsAppConnectStatusKey() });
            await onChanged();
        } catch (error) {
            toast.error(serverMessage(error) || t('connect.disconnectFailed'));
        } finally {
            setBusy(false);
        }
    };

    return (
        <Card className="rounded-lg">
            <CardHeader>
                <div className="flex flex-wrap items-start justify-between gap-3">
                    <div>
                        <CardTitle className="text-base">
                            {connection?.verified_name || t('connect.connectedTitle')}
                        </CardTitle>
                        <CardDescription>{connection?.display_number}</CardDescription>
                    </div>
                    {health && (
                        <StatusChip
                            text={
                                health.working ? t('connect.working') : t('connect.needsAttention')
                            }
                            textSize="text-caption"
                            status={health.working ? 'SUCCESS' : 'WARNING'}
                        />
                    )}
                </div>
            </CardHeader>
            <CardContent className="space-y-4">
                {healthQuery.isError && (
                    <p className="text-sm text-muted-foreground">{t('connect.healthUnknown')}</p>
                )}
                {health?.problem && (
                    <Alert variant="destructive">
                        <AlertDescription>{health.problem}</AlertDescription>
                    </Alert>
                )}
                {connection?.on_phone_app && (
                    <p className="text-sm text-muted-foreground">
                        {t('connect.phoneApp.keepOpen')}
                    </p>
                )}
                <p className="text-sm text-muted-foreground">{t('connect.paymentReminder')}</p>
                <MyButton buttonType="secondary" scale="small" onClick={() => setConfirming(true)}>
                    {t('connect.disconnect')}
                </MyButton>
            </CardContent>

            <MyDialog
                heading={t('connect.disconnectTitle')}
                open={confirming}
                onOpenChange={setConfirming}
                footer={
                    <div className="flex justify-end gap-2">
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => setConfirming(false)}
                        >
                            {t('editMode.cancel')}
                        </MyButton>
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            onClick={disconnect}
                            disable={busy}
                        >
                            {t('connect.disconnect')}
                        </MyButton>
                    </div>
                }
            >
                <div className="space-y-2 text-sm">
                    <p>{t('connect.disconnectWarning')}</p>
                    {connection?.on_phone_app && <p>{t('connect.phoneApp.disconnectOnPhone')}</p>}
                </div>
            </MyDialog>
        </Card>
    );
}

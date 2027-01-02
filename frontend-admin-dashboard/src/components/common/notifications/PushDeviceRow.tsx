import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { usePushDevice } from '@/hooks/usePushNotifications';
import { fetchPushReady, pushSettingsKeys, sendTestPush } from '@/services/push-settings';
import { cn } from '@/lib/utils';

/** Notifications on this device: what is the case now, and the button to turn them on or try them. */
export function PushDeviceRow({
    onlyWhenUseful = false,
    className,
}: {
    /** Hide it where turning on would change nothing (bell menu). */
    onlyWhenUseful?: boolean;
    className?: string;
}) {
    const { t } = useTranslation('settingsPushNotifications');
    const { status, turnOn } = usePushDevice();
    const { data: ready } = useQuery({
        queryKey: pushSettingsKeys.ready(),
        queryFn: fetchPushReady,
        staleTime: 10 * 60 * 1000,
        enabled: onlyWhenUseful,
        retry: false,
    });

    if (status === 'checking') return null;
    if (onlyWhenUseful && (!ready || status === 'unsupported')) return null;

    const handleTurnOn = async () => {
        const next = await turnOn();
        if (next === 'on') toast.success(t('device.turnedOn'));
        else if (next === 'failed') toast.error(t('device.status.failed'));
    };
    const handleTest = async () => {
        try {
            const outcome = await sendTestPush();
            if (outcome === 'SENT') toast.success(t('device.test.SENT'));
            else toast.error(t(`device.test.${outcome}`));
        } catch {
            toast.error(t('device.test.FAILED'));
        }
    };

    return (
        <div className={cn('flex items-center justify-between gap-4', className)}>
            <div className="min-w-0">
                <p className="text-body font-medium text-neutral-800">
                    {t(`device.status.${status}`)}
                </p>
                <p className="text-caption text-neutral-600">{t(`device.hint.${status}`)}</p>
            </div>
            {(status === 'off' || status === 'failed') && (
                <MyButton
                    type="button"
                    buttonType="primary"
                    scale="small"
                    className="shrink-0"
                    onAsyncClick={handleTurnOn}
                >
                    {t('device.turnOn')}
                </MyButton>
            )}
            {status === 'on' && (
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="small"
                    className="shrink-0"
                    onAsyncClick={handleTest}
                >
                    {t('device.sendTest')}
                </MyButton>
            )}
        </div>
    );
}

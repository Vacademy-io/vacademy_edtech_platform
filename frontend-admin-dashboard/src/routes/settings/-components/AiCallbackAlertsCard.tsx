import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { MyButton } from '@/components/design-system/button';
import { SectionCard } from '@/components/design-system/section-card';
import {
    getEngagementSettings,
    normalizeAiCallbackAlerts,
    saveAiCallbackAlerts,
    type AiCallbackAlerts,
} from '../-services/engagement-settings';

/**
 * Settings → AI Calling → who is told when a lead asks the AI to call back and a person is needed.
 * Each switch saves at once. The switches stay disabled until the saved values have loaded.
 */
export function AiCallbackAlertsCard() {
    const { t } = useTranslation('settingsAiCalling');
    const queryClient = useQueryClient();
    const { data, isError, isFetching, refetch } = useQuery({
        queryKey: ['engagement-settings'],
        queryFn: getEngagementSettings,
    });
    const save = useMutation({
        mutationFn: saveAiCallbackAlerts,
        onSuccess: async () => {
            await queryClient.invalidateQueries({ queryKey: ['engagement-settings'] });
            toast.success(t('toast.settingsSaved'));
        },
        onError: () => toast.error(t('toast.settingsSaveFailed')),
    });

    const saved = normalizeAiCallbackAlerts(data?.extra.aiCallbackAlerts);
    const shown = save.isPending ? save.variables : saved;
    const rows: { key: keyof AiCallbackAlerts; id: string }[] = [
        { key: 'admins', id: 'callback-alert-admins' },
        { key: 'counsellor', id: 'callback-alert-counsellor' },
    ];

    return (
        <SectionCard
            title={t('callbackAlerts.title')}
            description={t('callbackAlerts.description')}
            bodyClassName="space-y-4"
        >
            {isError && !data ? (
                <div className="flex flex-wrap items-center gap-3 text-body text-danger-600">
                    <span>{t('callbackAlerts.loadFailed')}</span>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        disable={isFetching}
                        onClick={() => void refetch()}
                    >
                        {t('callbackAlerts.retry')}
                    </MyButton>
                </div>
            ) : (
                rows.map(({ key, id }) => (
                    <div key={key} className="flex items-center justify-between gap-4">
                        <Label htmlFor={id} className="cursor-pointer">
                            {t(`callbackAlerts.${key}`)}
                        </Label>
                        <Switch
                            id={id}
                            checked={Boolean(data) && shown[key]}
                            disabled={!data || save.isPending}
                            onCheckedChange={(v) => save.mutate({ ...saved, [key]: v })}
                        />
                    </div>
                ))
            )}
        </SectionCard>
    );
}

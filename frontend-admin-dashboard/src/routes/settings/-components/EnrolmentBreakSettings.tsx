/**
 * Settings → Breaks and holds: the institute switch for learner breaks (docs/ENROLMENT_BREAKS.md).
 * Off by default; while off, no breaks UI appears anywhere and the server refuses new breaks.
 */
import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { ClockCounterClockwise } from '@phosphor-icons/react';
import { Switch } from '@/components/ui/switch';
import { Label } from '@/components/ui/label';
import { Skeleton } from '@/components/ui/skeleton';
import { Explainer, Explainers } from '@/components/settings/shell/explainer';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import {
    ENROLMENT_BREAK_SETTINGS_DEFAULTS,
    ENROLMENT_BREAK_SETTINGS_QUERY_KEY,
    ENROLMENT_BREAKS_QUERY_KEY,
    fetchEnrolmentBreakSettingsStrict,
    saveEnrolmentBreakSettings,
    type EnrolmentBreakSettings as Settings,
} from '@/services/enrolment-breaks';
import { SectionCard } from '@/components/design-system/section-card';
import { PageHeader } from '@/components/design-system/page-header';

export default function EnrolmentBreakSettings() {
    const { t } = useTranslation('settingsBreaks');
    const queryClient = useQueryClient();
    const [settings, setSettings] = useState<Settings>(ENROLMENT_BREAK_SETTINGS_DEFAULTS);
    const [hasChanges, setHasChanges] = useState(false);

    const { data, isLoading, isError, refetch } = useQuery({
        queryKey: [ENROLMENT_BREAK_SETTINGS_QUERY_KEY, 'page'],
        queryFn: fetchEnrolmentBreakSettingsStrict,
    });

    useEffect(() => {
        if (data) {
            setSettings(data);
            setHasChanges(false);
        }
    }, [data]);

    const { mutateAsync: save } = useMutation({
        mutationFn: saveEnrolmentBreakSettings,
        onSuccess: () => {
            toast.success(t('saved'));
            setHasChanges(false);
            queryClient.invalidateQueries({ queryKey: [ENROLMENT_BREAK_SETTINGS_QUERY_KEY] });
            queryClient.invalidateQueries({ queryKey: [ENROLMENT_BREAKS_QUERY_KEY] });
        },
        onError: () => toast.error(t('saveFailed')),
    });

    return (
        <div className="space-y-6">
            <PageHeader title={t('title')} description={t('description')} />
<SectionCard bodyClassName="space-y-6">
                    {isLoading && <Skeleton className="h-6 w-48" />}
                    {isError && (
                        <div className="flex items-center gap-3 text-body text-danger-600">
                            {t('loadFailed')}
                            <MyButton
                                type="button"
                                buttonType="text"
                                scale="small"
                                onClick={() => refetch()}
                            >
                                {t('retry')}
                            </MyButton>
                        </div>
                    )}
                    {!isLoading && !isError && (
                        <div className="flex items-center justify-between gap-4">
                            <Label htmlFor="enrolment-breaks-enabled" className="cursor-pointer">
                                {t('toggleLabel')}
                            </Label>
                            <Switch
                                id="enrolment-breaks-enabled"
                                checked={settings.enabled}
                                onCheckedChange={(v) => {
                                    setSettings((prev) => ({ ...prev, enabled: v }));
                                    setHasChanges(true);
                                }}
                            />
                        </div>
                    )}

                    <Explainers>
                        <Explainer
                            title={t('hold.title')}
                            points={[t('hold.point1'), t('hold.point2'), t('hold.point3')]}
                        />
                        <Explainer
                            title={t('pause.title')}
                            points={[t('pause.point1'), t('pause.point2'), t('pause.point3')]}
                        />
                        <Explainer
                            title={t('extra.title')}
                            points={[t('extra.point1'), t('extra.point2'), t('extra.point3')]}
                        />
                    </Explainers>

                    {!isLoading && !isError && (
                        <div className="space-y-1">
                            <Label htmlFor="keep-dates-after-days">{t('keepDates.label')}</Label>
                            <MyInput
                                id="keep-dates-after-days"
                                inputType="text"
                                input={
                                    settings.keep_dates_after_days == null
                                        ? ''
                                        : String(settings.keep_dates_after_days)
                                }
                                onChangeFunction={(e) => {
                                    const raw = e.target.value.trim();
                                    const n = Number(raw);
                                    if (raw !== '' && (!Number.isInteger(n) || n <= 0 || n > 365)) return;
                                    setSettings((prev) => ({
                                        ...prev,
                                        keep_dates_after_days: raw === '' ? null : n,
                                    }));
                                    setHasChanges(true);
                                }}
                                disabled={!settings.enabled}
                                className="w-full sm:w-40"
                            />
                            <p className="text-caption text-neutral-500">{t('keepDates.hint')}</p>
                        </div>
                    )}

                    <p className="text-caption text-neutral-500">{t('offNote')}</p>

                    <p className="flex items-start gap-2 text-caption text-neutral-500">
                        <ClockCounterClockwise className="mt-0.5 size-4 shrink-0" />
                        {t('audit')}
                    </p>

                    <div className="flex justify-end">
                        <MyButton
                            type="button"
                            buttonType="primary"
                            scale="medium"
                            disable={!hasChanges || isLoading}
                            onAsyncClick={() => save(settings)}
                            loadingText={t('saving')}
                        >
                            {t('save')}
                        </MyButton>
                    </div>
                </SectionCard>
        </div>
    );
}

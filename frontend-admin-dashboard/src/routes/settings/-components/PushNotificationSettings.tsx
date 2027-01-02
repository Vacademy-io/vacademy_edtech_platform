/**
 * Settings → Push notifications: which pushes go out to learners and to staff, and the quiet
 * hours. Only push: the bell, email and WhatsApp keep their own settings.
 */
import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Info } from '@phosphor-icons/react';
import { Switch } from '@/components/ui/switch';
import { Label } from '@/components/ui/label';
import { Skeleton } from '@/components/ui/skeleton';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { SectionCard } from '@/components/design-system/section-card';
import { PageHeader } from '@/components/design-system/page-header';
import { PushDeviceRow } from '@/components/common/notifications/PushDeviceRow';
import { getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { RoleTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import {
    fetchPushSettings,
    pushSettingsKeys,
    savePushSettings,
    type PushSettings,
} from '@/services/push-settings';
import { REPORT_TIMEZONES } from './LeadReportSettings';

const AUDIENCES = ['LEARNER', 'STAFF'] as const;

export default function PushNotificationSettings() {
    const { t } = useTranslation('settingsPushNotifications');
    const queryClient = useQueryClient();
    const { data, isLoading, isError, refetch } = useQuery({
        queryKey: pushSettingsKeys.settings(),
        queryFn: fetchPushSettings,
    });
    const [s, setS] = useState<PushSettings | null>(null);
    const [dirty, setDirty] = useState(false);

    useEffect(() => {
        if (!data) return;
        setS(data);
        setDirty(false);
    }, [data]);

    const { mutateAsync } = useMutation({
        mutationFn: savePushSettings,
        onSuccess: (saved) => {
            queryClient.setQueryData(pushSettingsKeys.settings(), saved);
            toast.success(t('saved'));
        },
        onError: () => toast.error(t('saveFailed')),
    });

    if (isError) {
        return (
            <div className="flex items-center gap-3 text-body text-danger-600">
                {t('loadFailed')}
                <MyButton type="button" buttonType="text" scale="small" onClick={() => refetch()}>
                    {t('retry')}
                </MyButton>
            </div>
        );
    }
    if (isLoading || !s) {
        return (
            <div className="space-y-4">
                <Skeleton className="h-40 w-full" />
                <Skeleton className="h-64 w-full" />
            </div>
        );
    }

    const patch = (p: Partial<PushSettings>) => {
        setS({ ...s, ...p });
        setDirty(true);
    };
    const setUse = (key: string, on: boolean) =>
        patch({ use_cases: s.use_cases.map((u) => (u.key === key ? { ...u, on } : u)) });

    const badHours =
        s.quiet_enabled && (!s.quiet_start || !s.quiet_end || s.quiet_start === s.quiet_end);
    const timezones = (REPORT_TIMEZONES as readonly string[]).includes(s.timezone)
        ? REPORT_TIMEZONES
        : [s.timezone, ...REPORT_TIMEZONES];
    const audienceLabel = {
        LEARNER: getTerminologyPlural(RoleTerms.Learner, SystemTerms.Learner),
        STAFF: t('staff'),
    };
    const note = !s.ready ? t('notReady') : !s.saved ? t('notSaved') : null;

    return (
        <div className="space-y-6">
            <PageHeader title={t('title')} description={t('description')} />

            {note && (
                <p className="flex items-start gap-2 rounded-lg border border-neutral-200 bg-neutral-50 p-4 text-body text-neutral-700">
                    <Info className="mt-0.5 size-4 shrink-0 text-primary-500" />
                    {note}
                </p>
            )}

            <SectionCard bodyClassName="space-y-4">
                <div className="flex items-center justify-between gap-4">
                    <Label htmlFor="push-enabled" className="cursor-pointer">
                        <span className="block">{t('master.label')}</span>
                        <span className="block text-caption font-normal text-neutral-500">
                            {t('master.hint')}
                        </span>
                    </Label>
                    <Switch
                        id="push-enabled"
                        checked={s.enabled}
                        onCheckedChange={(enabled) => patch({ enabled })}
                    />
                </div>
            </SectionCard>

            <SectionCard title={t('which.title')} description={t('which.description')}>
                {/* Tabs fall back to left-to-right unless told. */}
                <Tabs
                    defaultValue="LEARNER"
                    dir={document.documentElement.dir === 'rtl' ? 'rtl' : 'ltr'}
                >
                    <TabsList>
                        {AUDIENCES.map((a) => (
                            <TabsTrigger key={a} value={a}>
                                {audienceLabel[a]}
                            </TabsTrigger>
                        ))}
                    </TabsList>
                    {AUDIENCES.map((a) => {
                        const uses = s.use_cases.filter((u) => u.audience === a);
                        return (
                            <TabsContent key={a} value={a} className="space-y-6 pt-2">
                                {[...new Set(uses.map((u) => u.group))].map((group) => (
                                    <div key={group}>
                                        <p className="text-caption font-semibold text-neutral-500">
                                            {t(`groups.${group}`, { defaultValue: group })}
                                        </p>
                                        <div className="divide-y divide-neutral-200">
                                            {uses
                                                .filter((u) => u.group === group)
                                                .map((u) => (
                                                    <div
                                                        key={u.key}
                                                        className="flex items-center justify-between gap-4 py-3"
                                                    >
                                                        <Label
                                                            htmlFor={`push-${u.key}`}
                                                            className="cursor-pointer"
                                                        >
                                                            <span className="block">
                                                                {t(`uses.${u.key}`, {
                                                                    defaultValue: u.key,
                                                                })}
                                                            </span>
                                                            {s.quiet_enabled &&
                                                                u.ignores_quiet_hours && (
                                                                    <span className="block text-caption font-normal text-neutral-500">
                                                                        {t('quiet.alsoDuring')}
                                                                    </span>
                                                                )}
                                                        </Label>
                                                        <Switch
                                                            id={`push-${u.key}`}
                                                            checked={u.on}
                                                            disabled={!s.enabled}
                                                            onCheckedChange={(on) =>
                                                                setUse(u.key, on)
                                                            }
                                                        />
                                                    </div>
                                                ))}
                                        </div>
                                    </div>
                                ))}
                            </TabsContent>
                        );
                    })}
                </Tabs>
            </SectionCard>

            <SectionCard
                title={t('quiet.title')}
                description={t('quiet.description')}
                bodyClassName="space-y-4"
            >
                <div className="flex items-center justify-between gap-4">
                    <Label htmlFor="push-quiet" className="cursor-pointer">
                        {t('quiet.label')}
                    </Label>
                    <Switch
                        id="push-quiet"
                        checked={s.quiet_enabled}
                        onCheckedChange={(quiet_enabled) => patch({ quiet_enabled })}
                    />
                </div>
                {s.quiet_enabled && (
                    <div className="flex flex-wrap items-end gap-4">
                        {(['quiet_start', 'quiet_end'] as const).map((field) => (
                            <div key={field} className="space-y-1">
                                <Label htmlFor={`push-${field}`}>{t(`quiet.${field}`)}</Label>
                                <MyInput
                                    id={`push-${field}`}
                                    inputType="time"
                                    input={s[field]}
                                    onChangeFunction={(e) => patch({ [field]: e.target.value })}
                                    className="w-36"
                                />
                            </div>
                        ))}
                        <div className="space-y-1">
                            <Label htmlFor="push-timezone">{t('quiet.timezone')}</Label>
                            <Select
                                value={s.timezone}
                                onValueChange={(timezone) => patch({ timezone })}
                            >
                                <SelectTrigger id="push-timezone" className="w-60">
                                    <SelectValue />
                                </SelectTrigger>
                                <SelectContent>
                                    {timezones.map((z) => (
                                        <SelectItem key={z} value={z}>
                                            {z}
                                        </SelectItem>
                                    ))}
                                </SelectContent>
                            </Select>
                        </div>
                    </div>
                )}
                {badHours && <p className="text-caption text-danger-600">{t('quiet.bad')}</p>}
            </SectionCard>

            <SectionCard title={t('device.title')} description={t('device.description')}>
                <PushDeviceRow />
            </SectionCard>

            <div className="sticky bottom-0 flex justify-end border-t border-neutral-200 bg-card py-3">
                <MyButton
                    type="button"
                    buttonType="primary"
                    scale="medium"
                    // Saving the suggestion as it stands is a real choice the first time.
                    disable={badHours || (!dirty && s.saved)}
                    onAsyncClick={async () => void (await mutateAsync(s))}
                    loadingText={t('saving')}
                >
                    {t('save')}
                </MyButton>
            </div>
        </div>
    );
}

import { useEffect, useState } from 'react';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Switch } from '@/components/ui/switch';
import { Label } from '@/components/ui/label';
import { MyButton } from '@/components/design-system/button';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { GET_INSITITUTE_SETTINGS } from '@/constants/urls';
import { getInstituteId } from '@/constants/helper';
import {
    CAPTURE_SURFACES,
    SCREEN_CAPTURE_PROTECTION_QUERY_KEY,
    SCREEN_CAPTURE_PROTECTION_SETTING_KEY,
    type CaptureRoleRule,
    type CaptureSurface,
    type ScreenCaptureProtectionData,
} from '@/lib/screen-capture-protection';

const SAVE_URL = GET_INSITITUTE_SETTINGS.replace('/get', '/save-setting');

/** Throws on a failed read, so a save never writes over roles it could not see. */
const fetchLatest = async (): Promise<ScreenCaptureProtectionData> => {
    const response = await authenticatedAxiosInstance({
        method: 'GET',
        url: GET_INSITITUTE_SETTINGS,
        params: { instituteId: getInstituteId(), settingKey: SCREEN_CAPTURE_PROTECTION_SETTING_KEY },
    });
    const data = response.data?.data;
    return data && typeof data === 'object' ? data : {};
};

const fetchData = async (): Promise<ScreenCaptureProtectionData> => {
    try {
        return await fetchLatest();
    } catch {
        return {};
    }
};

const saveData = async (data: ScreenCaptureProtectionData): Promise<void> => {
    const instituteId = getInstituteId();
    await authenticatedAxiosInstance.post(
        SAVE_URL,
        { setting_name: 'Screen Capture Protection', setting_data: data },
        { params: { instituteId, settingKey: SCREEN_CAPTURE_PROTECTION_SETTING_KEY } }
    );
};

// Off by default; once switched on, every platform is covered until the admin unticks one.
const toRule = (stored: CaptureRoleRule | undefined): Required<CaptureRoleRule> => ({
    enabled: stored?.enabled === true,
    mobile: stored?.mobile !== false,
    desktop: stored?.desktop !== false,
    web: stored?.web !== false,
});

interface ScreenCaptureProtectionCardProps {
    /** Canonical stored role key (ADMIN / TEACHER / LEARNER or a custom role name, uppercased). */
    roleKey: string;
    /** Display label for this role, used in the card copy. */
    roleLabel: string;
}

/**
 * Per-role "Block screenshots & screen recording". When on, the admin picks the apps it applies
 * to: mobile & tablet app, Windows & Mac app, web browser (best effort: the page goes black when
 * it loses focus). Edits just this role's entry in SCREEN_CAPTURE_PROTECTION_SETTING.
 */
export default function ScreenCaptureProtectionCard({
    roleKey,
    roleLabel,
}: ScreenCaptureProtectionCardProps) {
    const { t } = useTranslation('settingsScreenCaptureProtectionCard');
    const queryClient = useQueryClient();
    const [rule, setRule] = useState<Required<CaptureRoleRule>>(toRule(undefined));
    const [dirty, setDirty] = useState(false);

    const { data, isLoading } = useQuery({
        queryKey: [SCREEN_CAPTURE_PROTECTION_QUERY_KEY],
        queryFn: fetchData,
        staleTime: 5 * 60 * 1000,
    });

    useEffect(() => {
        if (data) {
            setRule(toRule(data.roles?.[roleKey]));
            setDirty(false);
        }
    }, [data, roleKey]);

    const update = (patch: Partial<CaptureRoleRule>) => {
        setRule((prev) => ({ ...prev, ...patch }));
        setDirty(true);
    };

    const { mutate: save, isPending: saving } = useMutation({
        mutationFn: async () => {
            // Re-read so a save never drops another role changed since this page loaded.
            const latest = await fetchLatest();
            const roles = { ...(latest.roles ?? {}), [roleKey]: rule };
            return saveData({ version: 1, roles });
        },
        onSuccess: () => {
            toast.success(t('toasts.saveSuccess'));
            setDirty(false);
            queryClient.invalidateQueries({ queryKey: [SCREEN_CAPTURE_PROTECTION_QUERY_KEY] });
        },
        onError: () => {
            toast.error(t('toasts.saveFailed'));
        },
    });

    if (isLoading) return null;

    const noPlatform = rule.enabled && CAPTURE_SURFACES.every((s) => !rule[s]);

    return (
        <Card>
            <CardHeader>
                <CardTitle>{t('card.title')}</CardTitle>
                <CardDescription>{t('card.description', { role: roleLabel })}</CardDescription>
            </CardHeader>
            <CardContent className="space-y-4">
                <div className="flex items-center justify-between gap-3">
                    <Label
                        htmlFor={`screen-capture-${roleKey}`}
                        className="cursor-pointer text-sm font-medium text-neutral-800"
                    >
                        {t('toggle.label')}
                    </Label>
                    <Switch
                        id={`screen-capture-${roleKey}`}
                        checked={rule.enabled}
                        onCheckedChange={(v) => update({ enabled: v })}
                    />
                </div>

                {rule.enabled && (
                    <div className="space-y-3 rounded-md border border-neutral-200 p-4">
                        <p className="text-sm font-medium text-neutral-700">
                            {t('platforms.heading')}
                        </p>
                        {CAPTURE_SURFACES.map((surface: CaptureSurface) => (
                            <div key={surface} className="flex items-start justify-between gap-3">
                                <Label
                                    htmlFor={`screen-capture-${roleKey}-${surface}`}
                                    className="flex cursor-pointer flex-col gap-1"
                                >
                                    <span className="text-sm font-medium text-neutral-800">
                                        {t(`platforms.${surface}.label`)}
                                    </span>
                                    <span className="text-xs font-normal text-neutral-500">
                                        {t(`platforms.${surface}.hint`)}
                                    </span>
                                </Label>
                                <Switch
                                    id={`screen-capture-${roleKey}-${surface}`}
                                    checked={rule[surface]}
                                    onCheckedChange={(v) => update({ [surface]: v })}
                                />
                            </div>
                        ))}
                        {noPlatform && (
                            <p className="text-xs text-warning-600">{t('platforms.noneWarning')}</p>
                        )}
                    </div>
                )}

                <div className="flex justify-end border-t pt-4">
                    <MyButton
                        buttonType="primary"
                        onClick={() => save()}
                        disable={saving || !dirty}
                    >
                        {saving ? t('button.saving') : t('button.save')}
                    </MyButton>
                </div>
            </CardContent>
        </Card>
    );
}

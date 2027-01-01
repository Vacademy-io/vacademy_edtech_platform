import { useEffect, useState } from 'react';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Switch } from '@/components/ui/switch';
import { Label } from '@/components/ui/label';
import { MyButton } from '@/components/design-system/button';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { GET_INSITITUTE_SETTINGS } from '@/constants/urls';
import { getInstituteId } from '@/constants/helper';
import {
    CAPTURE_SURFACES,
    LEARNER_DEFAULT_RULE,
    SCREEN_CAPTURE_PROTECTION_QUERY_KEY,
    SCREEN_CAPTURE_PROTECTION_SETTING_KEY,
    type CaptureRoleRule,
    type CaptureSurface,
    type ScreenCaptureProtectionData,
} from '@/lib/screen-capture-protection';
import { SectionCard } from '@/components/design-system/section-card';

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

// Off by default for staff, on inside lessons for learners; once switched on, every platform is covered until the admin unticks one.
const toRule = (
    saved: CaptureRoleRule | undefined,
    roleKey?: string
): Required<CaptureRoleRule> => {
    const stored = saved ?? (roleKey === 'LEARNER' ? LEARNER_DEFAULT_RULE : undefined);
    return {
        enabled: stored?.enabled === true,
        mobile: stored?.mobile !== false,
        desktop: stored?.desktop !== false,
        web: stored?.web !== false,
        lessonsOnly: stored?.lessonsOnly === true,
    };
};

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
            setRule(toRule(data.roles?.[roleKey], roleKey));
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
        <SectionCard
            title={t('card.title')}
            description={t('card.description', { role: roleLabel })}
            bodyClassName="space-y-4"
        >
                <div className="flex items-center justify-between gap-3">
                    <Label
                        htmlFor={`screen-capture-${roleKey}`}
                        className="cursor-pointer text-sm font-medium text-neutral-800"
                    >
                        {t('toggle.label')}
                    </Label>
                    <Switch aria-label={t('toggle.label')}
                        id={`screen-capture-${roleKey}`}
                        checked={rule.enabled}
                        onCheckedChange={(v) => update({ enabled: v })}
                    />
                </div>

                {rule.enabled && (
                    <div className="space-y-3 border-t border-neutral-100 pt-4 first:border-t-0 first:pt-0">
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
                                <Switch aria-label={t(`platforms.${surface}.label`)}
                                    id={`screen-capture-${roleKey}-${surface}`}
                                    checked={rule[surface]}
                                    onCheckedChange={(v) => update({ [surface]: v })}
                                />
                            </div>
                        ))}
                        {roleKey === 'LEARNER' && (
                            <div className="flex items-start justify-between gap-3">
                                <Label
                                    htmlFor={`screen-capture-${roleKey}-lessons`}
                                    className="flex cursor-pointer flex-col gap-1"
                                >
                                    <span className="text-sm font-medium text-neutral-800">
                                        {t('lessonsOnly.label')}
                                    </span>
                                    <span className="text-xs font-normal text-neutral-500">
                                        {t('lessonsOnly.hint')}
                                    </span>
                                </Label>
                                <Switch
                                    aria-label={t('lessonsOnly.label')}
                                    id={`screen-capture-${roleKey}-lessons`}
                                    checked={rule.lessonsOnly}
                                    onCheckedChange={(v) => update({ lessonsOnly: v })}
                                />
                            </div>
                        )}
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
            </SectionCard>
    );
}

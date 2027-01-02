import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Switch } from '@/components/ui/switch';
import { Label } from '@/components/ui/label';
import { SectionCard } from '@/components/design-system/section-card';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { GET_INSITITUTE_SETTINGS } from '@/constants/urls';
import { getInstituteId } from '@/constants/helper';
import {
    LEARNER_DEFAULT_RULE,
    SCREEN_CAPTURE_PROTECTION_QUERY_KEY,
    SCREEN_CAPTURE_PROTECTION_SETTING_KEY,
    type CaptureRoleRule,
} from '@/lib/screen-capture-protection';

const SLIDE_WATERMARK_SETTING_KEY = 'SLIDE_WATERMARK_SETTING';
const QUERY_KEY = 'protect-my-content';
const SAVE_URL = GET_INSITITUTE_SETTINGS.replace('/get', '/save-setting');

interface RoleBlob<T> {
    version?: number;
    roles?: Record<string, T>;
}
interface State {
    watermark: RoleBlob<{ enabled?: boolean }>;
    capture: RoleBlob<CaptureRoleRule>;
}

/** Throws on a failed read, so a save never writes over what it could not see. */
async function read<T>(settingKey: string): Promise<RoleBlob<T>> {
    const response = await authenticatedAxiosInstance({
        method: 'GET',
        url: GET_INSITITUTE_SETTINGS,
        params: { instituteId: getInstituteId(), settingKey },
    });
    const data = response.data?.data;
    return data && typeof data === 'object' ? data : {};
}

const readBoth = async (): Promise<State> => {
    const [watermark, capture] = await Promise.all([
        read<{ enabled?: boolean }>(SLIDE_WATERMARK_SETTING_KEY),
        read<CaptureRoleRule>(SCREEN_CAPTURE_PROTECTION_SETTING_KEY),
    ]);
    return { watermark, capture };
};

const write = (settingKey: string, name: string, data: unknown) =>
    authenticatedAxiosInstance.post(
        SAVE_URL,
        { setting_name: name, setting_data: data },
        { params: { instituteId: getInstituteId(), settingKey } }
    );

/**
 * One switch for learners: their name over lessons, and no screenshots or recordings in the apps.
 * Both are on until an institute turns them off. The cards below fine-tune the screenshot block.
 */
export default function ProtectMyContentCard() {
    const { t } = useTranslation('settingsProtectMyContent');
    const queryClient = useQueryClient();
    const { data, isError } = useQuery({
        queryKey: [QUERY_KEY],
        queryFn: readBoth,
        staleTime: 60 * 1000,
    });

    const watermarkOn = data?.watermark.roles?.LEARNER?.enabled !== false;
    const captureOn = (data?.capture.roles?.LEARNER ?? LEARNER_DEFAULT_RULE).enabled === true;

    const { mutate, isPending } = useMutation({
        mutationFn: async (on: boolean) => {
            const latest = await readBoth();
            const saved = latest.capture.roles?.LEARNER ?? LEARNER_DEFAULT_RULE;
            await write(SLIDE_WATERMARK_SETTING_KEY, 'Slide Watermark', {
                version: 1,
                roles: { ...latest.watermark.roles, LEARNER: { enabled: on } },
            });
            await write(SCREEN_CAPTURE_PROTECTION_SETTING_KEY, 'Screen Capture Protection', {
                version: 1,
                roles: { ...latest.capture.roles, LEARNER: { ...saved, enabled: on } },
            });
        },
        onSuccess: (_result, on) => toast.success(t(on ? 'toasts.on' : 'toasts.off')),
        onError: () => toast.error(t('toasts.failed')),
        onSettled: () => {
            queryClient.invalidateQueries({ queryKey: [QUERY_KEY] });
            queryClient.invalidateQueries({ queryKey: [SCREEN_CAPTURE_PROTECTION_QUERY_KEY] });
        },
    });

    if (!data && !isError) return null;

    const parts = [
        { key: 'watermark', on: watermarkOn },
        { key: 'capture', on: captureOn },
    ];

    return (
        <SectionCard
            title={t('card.title')}
            description={t('card.description')}
            bodyClassName="space-y-4"
        >
            {isError ? (
                <p className="text-sm text-neutral-600">{t('loadFailed')}</p>
            ) : (
                <>
                    <div className="flex items-center justify-between gap-3">
                        <Label
                            htmlFor="protect-my-content"
                            className="cursor-pointer text-sm font-medium text-neutral-800"
                        >
                            {t('toggle.label')}
                        </Label>
                        <Switch
                            id="protect-my-content"
                            aria-label={t('toggle.label')}
                            checked={watermarkOn && captureOn}
                            disabled={isPending}
                            onCheckedChange={(on) => mutate(on)}
                        />
                    </div>
                    <ul className="space-y-2 text-sm text-neutral-600">
                        {parts.map((part) => (
                            <li key={part.key} className="flex items-start justify-between gap-3">
                                <span>{t(`parts.${part.key}`)}</span>
                                <span className="shrink-0 font-medium text-neutral-800">
                                    {t(part.on ? 'state.on' : 'state.off')}
                                </span>
                            </li>
                        ))}
                    </ul>
                    <p className="text-xs text-neutral-500">{t('limits')}</p>
                </>
            )}
        </SectionCard>
    );
}

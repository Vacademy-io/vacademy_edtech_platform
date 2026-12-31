import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CircleNotch, SpeakerHigh } from '@phosphor-icons/react';
import { toast } from 'sonner';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { MyButton } from '@/components/design-system/button';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { AI_SERVICE_BASE_URL } from '@/constants/urls';
import type { StudentReadAloudSettings } from '@/types/student-display-settings';

/** Read aloud in lessons: on or off, and whose voice. */
export function ReadAloudFields({
    value,
    onChange,
}: {
    value: StudentReadAloudSettings | undefined;
    onChange: (next: StudentReadAloudSettings) => void;
}) {
    const { t } = useTranslation('settingsStudentDisplay');
    const [sampling, setSampling] = useState(false);
    const audioRef = useRef<HTMLAudioElement | null>(null);
    const enabled = value?.enabled === true;
    const voice = value?.voice ?? 'FREE';
    const gender = value?.gender ?? 'FEMALE';

    useEffect(() => () => audioRef.current?.pause(), []);

    const playSample = async () => {
        audioRef.current?.pause();
        // Made inside the click, so the browser allows it to play after the wait.
        const audio = new Audio();
        audioRef.current = audio;
        setSampling(true);
        try {
            const { data } = await authenticatedAxiosInstance.post<{ url: string }>(
                `${AI_SERVICE_BASE_URL}/read-aloud/v1/sample`,
                { voice, gender }
            );
            audio.src = data.url;
            await audio.play();
        } catch {
            toast.error(t('readAloud.sampleFailed'));
        } finally {
            setSampling(false);
        }
    };

    return (
        <div className="flex flex-col gap-3 border-t border-neutral-100 pt-4 first:border-t-0 first:pt-0">
            <div className="flex items-start justify-between gap-4">
                <div>
                    <Label htmlFor="read-aloud-enabled" className="text-xs">
                        {t('readAloud.enabled')}
                    </Label>
                    <p className="text-xs text-muted-foreground">{t('readAloud.enabledHint')}</p>
                </div>
                <Switch
                    id="read-aloud-enabled"
                    checked={enabled}
                    onCheckedChange={(v) => onChange({ ...value, enabled: v })}
                />
            </div>
            {enabled && (
                <>
                    <div className="flex flex-wrap items-center gap-2">
                        <Label className="text-xs">{t('readAloud.voice')}</Label>
                        <Select
                            value={voice}
                            onValueChange={(v) =>
                                onChange({
                                    ...value,
                                    voice: v as StudentReadAloudSettings['voice'],
                                })
                            }
                        >
                            <SelectTrigger
                                className="h-8 w-56 text-xs"
                                aria-label={t('readAloud.voice')}
                            >
                                <SelectValue />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="FREE">{t('readAloud.free')}</SelectItem>
                                <SelectItem value="NATURAL">{t('readAloud.natural')}</SelectItem>
                                <SelectItem value="PREMIUM">{t('readAloud.premium')}</SelectItem>
                            </SelectContent>
                        </Select>
                        {voice !== 'FREE' && (
                            <>
                                <Select
                                    value={gender}
                                    onValueChange={(v) =>
                                        onChange({
                                            ...value,
                                            gender: v as StudentReadAloudSettings['gender'],
                                        })
                                    }
                                >
                                    <SelectTrigger
                                        className="h-8 w-32 text-xs"
                                        aria-label={t('readAloud.speaker')}
                                    >
                                        <SelectValue />
                                    </SelectTrigger>
                                    <SelectContent>
                                        <SelectItem value="FEMALE">
                                            {t('readAloud.female')}
                                        </SelectItem>
                                        <SelectItem value="MALE">{t('readAloud.male')}</SelectItem>
                                    </SelectContent>
                                </Select>
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="small"
                                    disable={sampling}
                                    onClick={playSample}
                                >
                                    {sampling ? (
                                        <CircleNotch className="animate-spin" />
                                    ) : (
                                        <SpeakerHigh />
                                    )}
                                    {t('readAloud.sample')}
                                </MyButton>
                            </>
                        )}
                    </div>
                    <p className="text-xs text-muted-foreground">
                        {t(
                            voice === 'FREE'
                                ? 'readAloud.freeHint'
                                : voice === 'NATURAL'
                                  ? 'readAloud.naturalHint'
                                  : 'readAloud.premiumHint'
                        )}
                    </p>
                </>
            )}
        </div>
    );
}

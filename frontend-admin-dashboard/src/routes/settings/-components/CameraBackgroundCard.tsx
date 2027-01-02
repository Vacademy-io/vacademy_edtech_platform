import { useRef } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Button } from '@/components/ui/button';
import {
    CAMERA_BACKGROUND_QUERY_KEY,
    getCameraBackground,
    removeCameraBackground,
    uploadCameraBackground,
} from '@/services/bbb-camera-background';
import { SectionCard } from '@/components/design-system/section-card';

const MAX_BYTES = 5 * 1024 * 1024;
const ACCEPT = 'image/jpeg,image/png';

interface CameraBackgroundCardProps {
    instituteId: string;
}

/** The message the server gave for a failed request, if it gave one. */
const serverMessage = (error: unknown): string | undefined => {
    const data = (error as { response?: { data?: { ex?: string; message?: string } } })?.response?.data;
    return data?.ex ?? data?.message;
};

/**
 * One fixed camera background for every teacher and student in this institute's Vacademy Meet
 * classes. Saved straight away (it has its own upload and remove, not the page's Save button),
 * and applies to classes started after it is set.
 */
export function CameraBackgroundCard({ instituteId }: CameraBackgroundCardProps) {
    const { t } = useTranslation('settingsLiveSession');
    const queryClient = useQueryClient();
    const fileInput = useRef<HTMLInputElement>(null);

    const { data, isLoading } = useQuery({
        queryKey: [...CAMERA_BACKGROUND_QUERY_KEY, instituteId],
        queryFn: () => getCameraBackground(instituteId),
        enabled: !!instituteId,
    });

    const onDone = (message: string) => {
        queryClient.invalidateQueries({ queryKey: CAMERA_BACKGROUND_QUERY_KEY });
        toast.success(message);
    };

    const upload = useMutation({
        mutationFn: (file: File) => uploadCameraBackground(instituteId, file),
        onSuccess: () => onDone(t('cameraBackground.saved')),
        onError: (error) => toast.error(serverMessage(error) ?? t('cameraBackground.saveFailed')),
    });
    const remove = useMutation({
        mutationFn: () => removeCameraBackground(instituteId),
        onSuccess: () => onDone(t('cameraBackground.removed')),
        onError: (error) => toast.error(serverMessage(error) ?? t('cameraBackground.removeFailed')),
    });

    const onPick = (file: File | undefined) => {
        if (fileInput.current) fileInput.current.value = '';
        if (!file) return;
        if (!ACCEPT.split(',').includes(file.type)) {
            toast.error(t('cameraBackground.wrongType'));
            return;
        }
        if (file.size > MAX_BYTES) {
            toast.error(t('cameraBackground.tooBig'));
            return;
        }
        upload.mutate(file);
    };

    const busy = upload.isPending || remove.isPending;

    return (
        <SectionCard
            title={t('cameraBackground.title')}
            description={t('cameraBackground.description')}
            bodyClassName="flex flex-col gap-4"
        >
                {isLoading ? (
                    <p className="text-sm text-neutral-500">{t('cameraBackground.loading')}</p>
                ) : data?.enabled && data.image_url ? (
                    <div className="flex flex-col gap-1.5">
                        {/* 4:3, like the camera frame BBB paints it on: what is cut here is cut in class. */}
                        <img
                            src={data.image_url}
                            alt={t('cameraBackground.previewAlt')}
                            className="h-48 w-64 rounded-md border border-neutral-200 object-cover"
                        />
                        <p className="text-xs text-neutral-500">{t('cameraBackground.previewNote')}</p>
                    </div>
                ) : (
                    <p className="text-sm text-neutral-500">{t('cameraBackground.none')}</p>
                )}

                <div className="flex flex-wrap gap-2">
                    <Button type="button" size="sm" disabled={busy} onClick={() => fileInput.current?.click()}>
                        {upload.isPending
                            ? t('cameraBackground.uploading')
                            : data?.enabled
                              ? t('cameraBackground.replace')
                              : t('cameraBackground.upload')}
                    </Button>
                    {data?.enabled && (
                        <Button
                            type="button"
                            size="sm"
                            variant="outline"
                            disabled={busy}
                            onClick={() => remove.mutate()}
                        >
                            {t('cameraBackground.remove')}
                        </Button>
                    )}
                    <input
                        ref={fileInput}
                        type="file"
                        accept={ACCEPT}
                        className="hidden"
                        onChange={(event) => onPick(event.target.files?.[0])}
                    />
                </div>

                <ul className="list-disc space-y-1 ps-5 text-xs text-neutral-500">
                    <li>{t('cameraBackground.noteSize')}</li>
                    <li>{t('cameraBackground.noteSafeArea')}</li>
                    <li>{t('cameraBackground.noteLocked')}</li>
                    <li>{t('cameraBackground.noteDevices')}</li>
                    <li>{t('cameraBackground.noteNewClasses')}</li>
                </ul>
            </SectionCard>
    );
}

import { useEffect, useRef, useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { useQuery } from '@tanstack/react-query';
import { toast } from 'sonner';
import * as pdfjs from 'pdfjs-dist';
import {
    ArrowsClockwise,
    CheckCircle,
    Info,
    UploadSimple,
    WarningCircle,
} from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { FileUploadComponent } from '@/components/design-system/file-upload';
import { Form } from '@/components/ui/form';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { readVideoDurationMillis } from '@/lib/video-duration';
import { getInstituteId } from '@/constants/helper';
import { PDF_WORKER_URL, SCORM_UPLOAD } from '@/constants/urls';
import { UploadFileInS3 } from '@/services/upload_file';
import { getSlideActivityStats } from '@/services/study-library/slide-operations/slide-activity-stats';
import {
    formatBytes,
    MAX_SCORM_BYTES,
} from '@/components/common/study-library/bulk-content-uploading/conventions';
import type { PaginatedResponse } from '@/types/study-library/activity-stats-response-type';
import { cn } from '@/lib/utils';
import type {
    AudioSlidePayload,
    DocumentSlidePayload,
    ScormSlide,
    ScormSlidePayload,
    Slide,
    VideoSlidePayload,
} from '../../-hooks/use-slides';
import { useContentStore } from '../../-stores/chapter-sidebar-store';
import { getScormUploadErrorMessage } from '../slides-sidebar/add-scorm-dialog';
import {
    applyReplacementLocally,
    buildAudioReplacePayload,
    buildPdfReplacePayload,
    buildScormReplacePayload,
    buildVideoReplacePayload,
    getReplaceableFileKind,
    goesLiveImmediately,
    isAcceptedReplacement,
    readAudioDurationMillis,
    REPLACE_ACCEPT,
    type ReplaceableFileKind,
} from './replace-slide-file';

export interface ReplaceSlideFileSavers {
    addUpdateDocumentSlide: (payload: DocumentSlidePayload) => Promise<unknown>;
    addUpdateVideoSlide: (payload: VideoSlidePayload) => Promise<unknown>;
    addUpdateAudioSlide: (payload: AudioSlidePayload) => Promise<unknown>;
    addUpdateScormSlide: (payload: ScormSlidePayload) => Promise<unknown>;
}

type Step = 'idle' | 'uploading' | 'saving';

const uploadToStorage = async (file: File, sourceId: string, publicUrl?: boolean) => {
    const fileId = await UploadFileInS3(
        file,
        () => false,
        'your-user-id',
        getInstituteId() ?? 'your-institute-id',
        sourceId,
        publicUrl
    );
    if (!fileId) throw new Error('Upload failed');
    return fileId;
};

/**
 * Replace the file behind a SCORM / PDF / uploaded-video / audio slide in place. Before anything
 * is uploaded it checks Activity Stats for the slide and, when learners already used it, says
 * plainly what happens to their data.
 */
export const ReplaceSlideFileDialog = ({
    open,
    onOpenChange,
    slide,
    kind,
    savers,
}: {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    slide: Slide;
    kind: ReplaceableFileKind;
    savers: ReplaceSlideFileSavers;
}) => {
    const { t } = useTranslation('studyLibraryReplaceSlideFile');
    const form = useForm<{ file: FileList | null }>({ defaultValues: { file: null } });
    const fileInputRef = useRef<HTMLInputElement | null>(null);
    const [file, setFile] = useState<File | null>(null);
    const [fileError, setFileError] = useState<string | null>(null);
    const [step, setStep] = useState<Step>('idle');
    const busy = step !== 'idle';

    useEffect(() => {
        if (!open) {
            setFile(null);
            setFileError(null);
            setStep('idle');
            form.reset({ file: null });
        }
    }, [open, form]);

    // Every batch, not just the one on screen: the same slide is shared by all of them.
    const activity = useQuery({
        ...getSlideActivityStats({ slideId: slide.id, page: 0, size: 1 }),
        enabled: open,
        staleTime: 0,
    });
    const learnersWithActivity =
        (activity.data as PaginatedResponse | undefined)?.totalElements ?? 0;
    const hasActivity = learnersWithActivity > 0;
    const hasVideoQuestions = kind === 'VIDEO' && (slide.video_slide?.questions?.length ?? 0) > 0;

    const pickFile = (picked: File) => {
        if (!isAcceptedReplacement(kind, picked)) {
            setFile(null);
            setFileError(t('errors.wrongType', { kind: t(`kinds.${kind}`) }));
            return;
        }
        if (kind === 'SCORM' && picked.size > MAX_SCORM_BYTES) {
            setFile(null);
            setFileError(
                t('errors.tooLarge', {
                    size: formatBytes(picked.size),
                    max: formatBytes(MAX_SCORM_BYTES),
                })
            );
            return;
        }
        setFileError(null);
        setFile(picked);
    };

    const replace = async () => {
        if (!file) return;
        try {
            let updated: Slide = slide;
            if (kind === 'SCORM') {
                setStep('uploading');
                const formData = new FormData();
                formData.append('file', file);
                let uploaded: ScormSlide & { compatibility_warnings?: string[] };
                try {
                    const response = await authenticatedAxiosInstance.post(SCORM_UPLOAD, formData, {
                        headers: { 'Content-Type': 'multipart/form-data' },
                    });
                    uploaded = response.data;
                } catch (err) {
                    throw new Error(getScormUploadErrorMessage(err, t));
                }
                setStep('saving');
                await savers.addUpdateScormSlide(buildScormReplacePayload(slide, uploaded.id));
                updated = applyReplacementLocally(slide, kind, {
                    scorm: {
                        id: uploaded.id,
                        launch_url: uploaded.launch_url,
                        launch_path: uploaded.launch_path,
                        original_file_id: uploaded.original_file_id,
                        scorm_version: uploaded.scorm_version,
                    },
                });
                if (uploaded.compatibility_warnings?.length) {
                    toast.warning(t('toasts.scormTrackingWarning'), { duration: 10000 });
                }
            } else if (kind === 'PDF') {
                let totalPages: number;
                try {
                    // Keep whatever worker another PDF screen already set; set one only if none is.
                    if (!pdfjs.GlobalWorkerOptions.workerSrc) {
                        pdfjs.GlobalWorkerOptions.workerSrc = PDF_WORKER_URL;
                    }
                    const pdf = await pdfjs.getDocument({
                        data: await file.arrayBuffer(),
                        isEvalSupported: false,
                    }).promise;
                    totalPages = pdf.numPages;
                    void pdf.destroy();
                } catch {
                    throw new Error(t('errors.pdfUnreadable'));
                }
                setStep('uploading');
                const fileId = await uploadToStorage(file, 'PDF_DOCUMENTS');
                setStep('saving');
                await savers.addUpdateDocumentSlide(
                    buildPdfReplacePayload(slide, fileId, totalPages)
                );
                updated = applyReplacementLocally(slide, kind, { fileId, totalPages });
            } else {
                let lengthMillis: number;
                try {
                    lengthMillis =
                        kind === 'VIDEO'
                            ? await readVideoDurationMillis(file)
                            : await readAudioDurationMillis(file);
                } catch {
                    throw new Error(t('errors.lengthUnreadable'));
                }
                setStep('uploading');
                const fileId = await uploadToStorage(file, 'ADMIN', true);
                setStep('saving');
                if (kind === 'VIDEO') {
                    await savers.addUpdateVideoSlide(
                        buildVideoReplacePayload(slide, fileId, lengthMillis)
                    );
                } else {
                    await savers.addUpdateAudioSlide(
                        buildAudioReplacePayload(slide, fileId, lengthMillis)
                    );
                }
                updated = applyReplacementLocally(slide, kind, { fileId, lengthMillis });
            }

            // Show the new file now; the slide list refetch fills in the rest.
            const { activeItem, setActiveItem } = useContentStore.getState();
            if (activeItem?.id === slide.id) setActiveItem(updated);
            toast.success(t('toasts.replaced'));
            onOpenChange(false);
        } catch (err) {
            console.error('Replace file failed:', err);
            const message = err instanceof Error && err.message ? err.message : t('errors.generic');
            toast.error(t('toasts.failed', { message }), { duration: 8000 });
            setStep('idle');
        }
    };

    const liveNow = goesLiveImmediately(kind, slide);

    return (
        <MyDialog
            heading={t('heading')}
            open={open}
            onOpenChange={(next) => !busy && onOpenChange(next)}
            dialogWidth="max-w-lg"
            footer={
                <div className="flex w-full justify-end gap-2">
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        disable={busy}
                        onClick={() => onOpenChange(false)}
                    >
                        {t('actions.cancel')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={!file || busy || activity.isLoading}
                        onClick={replace}
                    >
                        {step === 'uploading'
                            ? t('actions.uploading')
                            : step === 'saving'
                              ? t('actions.saving')
                              : hasActivity
                                ? t('actions.replaceAnyway')
                                : t('actions.replace')}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-4 text-body text-neutral-600">
                <p>{t(`intro.${kind}`)}</p>

                <Form {...form}>
                    <FileUploadComponent
                        fileInputRef={fileInputRef}
                        onFileSubmit={pickFile}
                        control={form.control}
                        name="file"
                        acceptedFileTypes={REPLACE_ACCEPT[kind].mime}
                        isUploading={busy}
                        className={cn(
                            'flex flex-col items-center gap-2 rounded-lg border-2 border-dashed p-6 text-center',
                            fileError
                                ? 'border-danger-300'
                                : 'border-primary-300 hover:border-primary-500'
                        )}
                    >
                        {file ? (
                            <CheckCircle size={32} weight="duotone" className="text-success-600" />
                        ) : (
                            <UploadSimple size={32} weight="duotone" className="text-primary-500" />
                        )}
                        <p className="font-medium text-neutral-700">
                            {file
                                ? t('dropzone.selected', { name: file.name })
                                : t('dropzone.title')}
                        </p>
                        <p className="text-caption text-neutral-500">
                            {file ? t('dropzone.change') : t(`dropzone.hint.${kind}`)}
                        </p>
                    </FileUploadComponent>
                </Form>
                {fileError && <p className="text-caption text-danger-600">{fileError}</p>}

                <div className="flex items-start gap-2 rounded-lg border border-info-200 bg-info-50 p-3 text-caption text-info-700">
                    <Info size={16} className="mt-0.5 shrink-0" />
                    <p>{liveNow ? t('live.now') : t('live.afterPublish')}</p>
                </div>

                {activity.isLoading ? (
                    <p className="flex items-center gap-2 text-caption text-neutral-500">
                        <ArrowsClockwise size={14} className="animate-spin" />
                        {t('activity.checking')}
                    </p>
                ) : activity.isError ? (
                    <div className="flex items-start gap-2 rounded-lg border border-warning-200 bg-warning-50 p-3 text-caption text-warning-700">
                        <WarningCircle size={16} weight="fill" className="mt-0.5 shrink-0" />
                        <p>{t('activity.checkFailed')}</p>
                    </div>
                ) : hasActivity ? (
                    <div className="flex items-start gap-2 rounded-lg border border-danger-200 bg-danger-50 p-3 text-caption text-danger-700">
                        <WarningCircle size={16} weight="fill" className="mt-0.5 shrink-0" />
                        <div className="flex flex-col gap-1">
                            <p className="font-semibold">
                                {t('activity.title', { count: learnersWithActivity })}
                            </p>
                            <p>{t(`activity.loss.${kind}`)}</p>
                        </div>
                    </div>
                ) : (
                    <p className="text-caption text-neutral-500">{t('activity.none')}</p>
                )}

                {hasVideoQuestions && (
                    <div className="flex items-start gap-2 rounded-lg border border-warning-200 bg-warning-50 p-3 text-caption text-warning-700">
                        <WarningCircle size={16} weight="fill" className="mt-0.5 shrink-0" />
                        <p>{t('videoQuestions')}</p>
                    </div>
                )}
            </div>
        </MyDialog>
    );
};

/** Header button for the active slide; renders nothing for slides that have no single file. */
export const ReplaceSlideFileButton = ({
    slide,
    savers,
}: {
    slide: Slide | null | undefined;
    savers: ReplaceSlideFileSavers;
}) => {
    const { t } = useTranslation('studyLibraryReplaceSlideFile');
    const [open, setOpen] = useState(false);
    const kind = getReplaceableFileKind(slide);
    if (!slide || !kind) return null;
    return (
        <>
            <MyButton
                buttonType="secondary"
                scale="medium"
                layoutVariant="default"
                title={t('buttonHint')}
                onClick={() => setOpen(true)}
            >
                <UploadSimple size={18} />
                <span className="hidden md:inline">{t('button')}</span>
            </MyButton>
            <ReplaceSlideFileDialog
                key={slide.id}
                open={open}
                onOpenChange={setOpen}
                slide={slide}
                kind={kind}
                savers={savers}
            />
        </>
    );
};

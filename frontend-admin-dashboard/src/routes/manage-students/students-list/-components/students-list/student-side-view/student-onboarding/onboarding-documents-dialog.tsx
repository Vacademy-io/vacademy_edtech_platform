/**
 * One person's papers on a documents step: see each file next to what was read from it, then
 * approve it or send it back. Reading only helps the eye; it never decides.
 */
import { useEffect, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import {
    ArrowsClockwise,
    Check,
    FileText,
    SpinnerGap,
    UploadSimple,
    Warning,
} from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import { formatDateTime } from '@/lib/formatters';
import { completeStepInstance } from '@/routes/audience-manager/onboarding/-services/onboarding-service';
import {
    fetchOnboardingDocuments,
    handInDocument,
    onboardingDocumentsKey,
    openDocumentFile,
    readDocumentAgain,
    reviewDocument,
    serverMessage,
    type OnboardingDocuments,
    type OnboardingHandIn,
} from '@/routes/audience-manager/onboarding/-services/step-types';

const NS = 'audienceManagerOnboardingStepTypes';
const ACCEPT = 'image/jpeg,image/png,image/webp,application/pdf';

const TONE: Record<OnboardingHandIn['status'] | 'MISSING', string> = {
    MISSING: 'bg-neutral-100 text-neutral-600',
    IN_REVIEW: 'bg-warning-50 text-warning-700',
    APPROVED: 'bg-success-50 text-success-700',
    SENT_BACK: 'bg-danger-50 text-danger-600',
};

type Paper = OnboardingDocuments['documents'][number];

export function OnboardingDocumentsDialog({
    stepInstanceId,
    stepName,
    onClose,
    onChanged,
}: {
    stepInstanceId: string;
    stepName: string;
    onClose: () => void;
    onChanged: () => void;
}) {
    const { t } = useTranslation(NS);
    const queryClient = useQueryClient();
    const { data, isLoading, isError } = useQuery({
        queryKey: onboardingDocumentsKey(stepInstanceId),
        queryFn: () => fetchOnboardingDocuments(stepInstanceId),
        refetchInterval: (query) =>
            query.state.data?.documents.some((d) => d.hand_in?.read_status === 'READING')
                ? 4000
                : false,
    });
    const onUpdated = (updated: OnboardingDocuments) => {
        queryClient.setQueryData(onboardingDocumentsKey(stepInstanceId), updated);
        onChanged();
    };
    const finish = useMutation({
        mutationFn: () => completeStepInstance(stepInstanceId, {}),
        onSuccess: () => {
            onChanged();
            onClose();
        },
        onError: (error) => toast.error(serverMessage(error, t('common.failed'))),
    });

    return (
        <MyDialog
            open
            onOpenChange={(o) => !o && onClose()}
            heading={stepName}
            dialogWidth="max-w-3xl"
            footer={
                data?.ready && data.can_upload ? (
                    <div className="flex w-full justify-end">
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            disable={finish.isPending}
                            onClick={() => finish.mutate()}
                        >
                            {t('staffDocuments.finish')}
                        </MyButton>
                    </div>
                ) : undefined
            }
        >
            <div className="flex flex-col gap-3 p-6">
                {isLoading ? (
                    <SpinnerGap className="mx-auto size-5 animate-spin text-neutral-400" />
                ) : isError || !data ? (
                    <p className="text-body text-danger-600">{t('common.loadFailed')}</p>
                ) : (
                    data.documents.map((paper) => (
                        <PaperCard
                            key={paper.key}
                            stepInstanceId={stepInstanceId}
                            paper={paper}
                            canUpload={data.can_upload}
                            canReview={data.can_review && data.review_required}
                            onUpdated={onUpdated}
                        />
                    ))
                )}
            </div>
        </MyDialog>
    );
}

function PaperCard({
    stepInstanceId,
    paper,
    canUpload,
    canReview,
    onUpdated,
}: {
    stepInstanceId: string;
    paper: Paper;
    canUpload: boolean;
    canReview: boolean;
    onUpdated: (updated: OnboardingDocuments) => void;
}) {
    const { t } = useTranslation(NS);
    const input = useRef<HTMLInputElement>(null);
    const [openIndex, setOpenIndex] = useState<number | null>(null);
    const [sendingBack, setSendingBack] = useState(false);
    const [note, setNote] = useState('');
    const handIn = paper.hand_in;
    const onError = (error: unknown) => toast.error(serverMessage(error, t('common.failed')));

    const upload = useMutation({
        mutationFn: (files: File[]) => handInDocument(stepInstanceId, paper.key, files),
        onSuccess: (updated) => {
            setOpenIndex(null);
            onUpdated(updated);
        },
        onError,
    });
    const review = useMutation({
        mutationFn: (approve: boolean) =>
            reviewDocument(stepInstanceId, handIn!.id, {
                approve,
                note: approve ? undefined : note.trim(),
            }),
        onSuccess: (updated) => {
            setSendingBack(false);
            setNote('');
            onUpdated(updated);
        },
        onError,
    });
    const readAgain = useMutation({
        mutationFn: () => readDocumentAgain(stepInstanceId, handIn!.id),
        onSuccess: onUpdated,
        onError,
    });

    const status = handIn?.status ?? 'MISSING';
    return (
        <section className="flex flex-col gap-3 rounded-lg border border-neutral-200 p-4">
            <div className="flex items-start justify-between gap-3">
                <div className="min-w-0">
                    <h3 className="text-body font-semibold text-neutral-900">{paper.name}</h3>
                    <p className="text-caption text-neutral-500">
                        {[
                            paper.required ? t('documents.required') : t('documents.optional'),
                            handIn && formatDateTime(handIn.uploaded_at),
                        ]
                            .filter(Boolean)
                            .join(' · ')}
                    </p>
                </div>
                <span
                    className={`shrink-0 rounded-full px-2.5 py-1 text-caption font-medium ${TONE[status]}`}
                >
                    {t(`documentStatus.${status}`)}
                </span>
            </div>

            {handIn?.review_note && (
                <p className="text-caption text-danger-600">{handIn.review_note}</p>
            )}

            {handIn && (
                <div className="flex flex-wrap gap-2">
                    {handIn.files.map((file, index) => (
                        <button
                            key={index}
                            type="button"
                            aria-expanded={openIndex === index}
                            onClick={() => setOpenIndex(openIndex === index ? null : index)}
                            className={`flex max-w-full items-center gap-1.5 rounded-md border px-2.5 py-1.5 text-caption ${
                                openIndex === index
                                    ? 'border-primary-500 bg-primary-50 text-primary-500'
                                    : 'border-neutral-200 text-neutral-700 hover:bg-neutral-50'
                            }`}
                        >
                            <FileText size={16} className="shrink-0" />
                            <span className="truncate">{file.name}</span>
                        </button>
                    ))}
                </div>
            )}
            {handIn && openIndex !== null && (
                <FilePreview
                    key={`${handIn.id}-${openIndex}`}
                    stepInstanceId={stepInstanceId}
                    documentId={handIn.id}
                    index={openIndex}
                    file={handIn.files[openIndex]}
                />
            )}

            {handIn && paper.is_read && (
                <Reading
                    handIn={handIn}
                    onReadAgain={
                        canUpload && !readAgain.isPending ? () => readAgain.mutate() : undefined
                    }
                />
            )}

            <div className="flex flex-wrap items-center gap-2">
                {canReview && handIn?.status === 'IN_REVIEW' && !sendingBack && (
                    <>
                        <MyButton
                            buttonType="primary"
                            scale="small"
                            disable={review.isPending}
                            onClick={() => review.mutate(true)}
                        >
                            <Check size={14} /> {t('staffDocuments.approve')}
                        </MyButton>
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => setSendingBack(true)}
                        >
                            {t('staffDocuments.sendBack')}
                        </MyButton>
                    </>
                )}
                {canUpload && handIn?.status !== 'APPROVED' && !sendingBack && (
                    <MyButton
                        buttonType={handIn ? 'text' : 'secondary'}
                        scale="small"
                        disable={upload.isPending}
                        onClick={() => input.current?.click()}
                    >
                        <UploadSimple size={14} />{' '}
                        {upload.isPending
                            ? t('staffDocuments.uploading')
                            : handIn
                              ? t('staffDocuments.replace')
                              : t('staffDocuments.upload')}
                    </MyButton>
                )}
                <input
                    ref={input}
                    type="file"
                    hidden
                    multiple
                    accept={ACCEPT}
                    aria-label={paper.name}
                    onChange={(e) => {
                        const files = Array.from(e.target.files ?? []);
                        e.target.value = '';
                        if (files.length > 0) upload.mutate(files);
                    }}
                />
            </div>

            {sendingBack && (
                <div className="flex flex-col gap-2">
                    <MyInput
                        inputType="text"
                        aria-label={t('staffDocuments.sendBackNote')}
                        inputPlaceholder={t('staffDocuments.sendBackNote')}
                        input={note}
                        onChangeFunction={(e) => setNote(e.target.value)}
                        className="sm:w-full"
                        maxLength={500}
                        autoFocus
                    />
                    <div className="flex justify-end gap-2">
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => setSendingBack(false)}
                        >
                            {t('common.cancel')}
                        </MyButton>
                        <MyButton
                            buttonType="primary"
                            scale="small"
                            disable={!note.trim() || review.isPending}
                            onClick={() => review.mutate(false)}
                        >
                            {t('staffDocuments.sendBack')}
                        </MyButton>
                    </div>
                </div>
            )}
        </section>
    );
}

function Reading({ handIn, onReadAgain }: { handIn: OnboardingHandIn; onReadAgain?: () => void }) {
    const { t } = useTranslation(NS);
    const { reading, read_status: status } = handIn;
    if (!status || status === 'OFF') return null;
    if (status === 'READING') {
        return (
            <p className="flex items-center gap-2 text-caption text-neutral-500">
                <SpinnerGap size={14} className="animate-spin" /> {t('reading.inProgress')}
            </p>
        );
    }
    const again = onReadAgain && (
        <MyButton buttonType="text" scale="small" onClick={onReadAgain}>
            <ArrowsClockwise size={14} /> {t('reading.again')}
        </MyButton>
    );
    if (status === 'FAILED' || !reading) {
        return (
            <div className="flex flex-wrap items-center gap-2 text-caption text-neutral-500">
                {t(`reading.errors.${handIn.read_error ?? 'UNAVAILABLE'}`)} {again}
            </div>
        );
    }
    const warnings = [
        reading.looks_right === false &&
            (reading.seen_as
                ? t('reading.wrongDocument', { seen: reading.seen_as })
                : t('reading.maybeWrongDocument')),
        reading.clear === false && t('reading.unclear'),
    ].filter(Boolean);
    return (
        <div className="flex flex-col gap-2 rounded-md bg-neutral-50 p-3">
            <div className="flex items-center justify-between">
                <p className="text-caption font-semibold text-neutral-700">{t('reading.title')}</p>
                {again}
            </div>
            {warnings.map((warning) => (
                <p key={String(warning)} className="flex gap-1.5 text-caption text-warning-700">
                    <Warning size={14} weight="fill" className="mt-0.5 shrink-0" /> {warning}
                </p>
            ))}
            <dl className="grid gap-x-4 gap-y-1.5 sm:grid-cols-2">
                {reading.values.map((v) => (
                    <div key={v.key} className="min-w-0">
                        <dt className="text-caption text-neutral-500">{v.label}</dt>
                        <dd className="break-words text-body text-neutral-900">
                            {v.value || (
                                <span className="text-neutral-400">{t('reading.notFound')}</span>
                            )}
                            {v.match === 'SAME' && (
                                <span className="ms-2 inline-flex items-center gap-1 text-caption text-success-700">
                                    <Check size={12} /> {t('reading.same')}
                                </span>
                            )}
                        </dd>
                        {v.match === 'DIFFERENT' && (
                            <p className="text-caption text-danger-600">
                                {t('reading.different', { value: v.on_profile ?? '' })}
                            </p>
                        )}
                    </div>
                ))}
            </dl>
        </div>
    );
}

function FilePreview({
    stepInstanceId,
    documentId,
    index,
    file,
}: {
    stepInstanceId: string;
    documentId: string;
    index: number;
    file?: { name: string; type: string };
}) {
    const { t } = useTranslation(NS);
    const [url, setUrl] = useState<string | null>(null);
    const [failed, setFailed] = useState(false);

    // Held only while it is on screen; an identity paper has no business in the query cache.
    useEffect(() => {
        let objectUrl: string | null = null;
        let gone = false;
        openDocumentFile(stepInstanceId, documentId, index)
            .then((blob) => {
                if (gone) return;
                objectUrl = URL.createObjectURL(blob);
                setUrl(objectUrl);
            })
            .catch(() => !gone && setFailed(true));
        return () => {
            gone = true;
            if (objectUrl) URL.revokeObjectURL(objectUrl);
        };
    }, [stepInstanceId, documentId, index]);

    if (failed) return <p className="text-caption text-danger-600">{t('common.loadFailed')}</p>;
    if (!url) return <SpinnerGap className="mx-auto size-5 animate-spin text-neutral-400" />;
    return file?.type === 'application/pdf' ? (
        <iframe
            src={url}
            title={file.name}
            className="h-96 w-full rounded-md border border-neutral-200"
        />
    ) : (
        <img
            src={url}
            alt={file?.name ?? ''}
            className="max-h-96 w-full rounded-md border border-neutral-200 object-contain"
        />
    );
}

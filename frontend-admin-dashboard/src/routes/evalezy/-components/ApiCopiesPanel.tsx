import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Eye } from '@phosphor-icons/react';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { StatusChip } from '@/components/design-system/status-chips';
import { FilePreviewDialog } from '@/routes/assessment/assessment-list/assessment-details/$assessmentId/$examType/$assesssmentType/$assessmentTab/-components/FilePreviewDialog';
import {
    anyRunning,
    API_COPIES_KEY,
    getApiCopyLink,
    knownStatus,
    listApiCopies,
    marksText,
    statusTone,
    type ApiCopy,
} from '../-lib/api-copies';

const POLL_MS = 15_000;

/**
 * Copies the institute's own system sent and checked through the public API. They are not made
 * in this app, so the bulk-check panel never lists them; this one does, each with an "API" tag.
 * It renders nothing when the test has none.
 */
export const ApiCopiesPanel = ({
    assessmentId,
    instituteId,
}: {
    assessmentId: string;
    instituteId: string;
}) => {
    const { t, i18n } = useTranslation('evalezy');
    const [opening, setOpening] = useState<string | null>(null);
    const [preview, setPreview] = useState<{ url: string; name: string } | null>(null);

    const { data: copies = [] } = useQuery({
        queryKey: [API_COPIES_KEY, assessmentId, instituteId],
        queryFn: () => listApiCopies(assessmentId, instituteId),
        enabled: Boolean(assessmentId && instituteId),
        retry: false,
        // New copies arrive from another system, so look again while any is still being checked.
        refetchInterval: (query) =>
            query.state.data && anyRunning(query.state.data) ? POLL_MS : false,
        refetchOnWindowFocus: true,
    });

    // An add-on to the page: a failed or missing read must never get in the way of the rest of it.
    if (copies.length === 0) return null;

    const open = async (copy: ApiCopy) => {
        setOpening(copy.attempt_id);
        try {
            const url = await getApiCopyLink(copy.attempt_id, instituteId);
            if (!url) throw new Error('no link');
            setPreview({ url, name: copy.candidate_name ?? copy.external_id ?? copy.attempt_id });
        } catch {
            toast.error(t('apiCopies.linkFailed'));
        } finally {
            setOpening(null);
        }
    };

    const dateText = (iso: string | null) =>
        iso
            ? new Intl.DateTimeFormat(i18n.language, {
                  dateStyle: 'medium',
                  timeStyle: 'short',
              }).format(new Date(iso))
            : '';

    return (
        <section className="flex flex-col gap-3 rounded-lg border border-neutral-200 bg-white p-4">
            <div className="flex flex-col gap-1">
                <h2 className="text-subtitle font-semibold text-neutral-800">
                    {t('apiCopies.title')}{' '}
                    <span className="text-body font-normal text-neutral-500">
                        ({t('apiCopies.count', { count: copies.length })})
                    </span>
                </h2>
                <p className="text-caption text-neutral-500">{t('apiCopies.subtitle')}</p>
            </div>
            <ul className="flex flex-col divide-y divide-neutral-100">
                {copies.map((copy) => {
                    const status = knownStatus(copy.status);
                    const marks = marksText(copy);
                    return (
                        <li
                            key={copy.attempt_id}
                            className="flex flex-wrap items-center justify-between gap-3 py-3"
                        >
                            <div className="flex min-w-0 flex-col gap-1">
                                <div className="flex min-w-0 items-center gap-2">
                                    <span
                                        title={t('apiCopies.tagHint')}
                                        className="shrink-0 rounded border border-primary-300 bg-primary-50 px-1.5 py-0.5 text-caption font-semibold leading-none text-primary-600"
                                    >
                                        {t('apiCopies.tag')}
                                    </span>
                                    <span className="truncate text-body font-medium text-neutral-800">
                                        {copy.candidate_name || t('apiCopies.unnamed')}
                                    </span>
                                </div>
                                <p className="text-caption text-neutral-500">
                                    {[
                                        copy.roll_number
                                            ? t('apiCopies.roll', { roll: copy.roll_number })
                                            : copy.external_id,
                                        copy.pages != null
                                            ? t('apiCopies.pages', { count: copy.pages })
                                            : null,
                                        copy.submitted_at
                                            ? t('apiCopies.sent', {
                                                  date: dateText(copy.submitted_at),
                                              })
                                            : null,
                                    ]
                                        .filter(Boolean)
                                        .join(' · ')}
                                </p>
                                {copy.error_message && (
                                    <p className="text-caption text-danger-600">
                                        {copy.error_message}
                                    </p>
                                )}
                            </div>
                            <div className="flex flex-wrap items-center gap-2">
                                {marks && (
                                    <span className="text-body font-semibold text-neutral-800">
                                        {marks.max
                                            ? t('apiCopies.marksOf', {
                                                  marks: marks.marks,
                                                  max: marks.max,
                                              })
                                            : t('apiCopies.marksOnly', { marks: marks.marks })}
                                    </span>
                                )}
                                {copy.needs_review && (
                                    <StatusChip
                                        text={t('apiCopies.reviewNeeded')}
                                        textSize="text-caption"
                                        status="WARNING"
                                        showIcon={false}
                                    />
                                )}
                                <StatusChip
                                    text={t(`apiCopies.status.${status}`)}
                                    textSize="text-caption"
                                    status={statusTone(status)}
                                />
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="small"
                                    disabled={
                                        !copy.checked_copy_available || opening === copy.attempt_id
                                    }
                                    title={
                                        copy.checked_copy_available
                                            ? undefined
                                            : t('apiCopies.notReady')
                                    }
                                    onClick={() => void open(copy)}
                                >
                                    <Eye size={16} />
                                    {t('apiCopies.viewCopy')}
                                </MyButton>
                            </div>
                        </li>
                    );
                })}
            </ul>
            <FilePreviewDialog
                open={preview !== null}
                onOpenChange={(next) => {
                    if (!next) setPreview(null);
                }}
                fileUrl={preview?.url ?? null}
                heading={t('apiCopies.previewHeading')}
                downloadName={`checked-copy-${preview?.name ?? ''}`}
            />
        </section>
    );
};

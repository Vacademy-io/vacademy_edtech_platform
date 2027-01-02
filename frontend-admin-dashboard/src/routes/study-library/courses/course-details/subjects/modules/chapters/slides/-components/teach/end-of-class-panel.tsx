import { useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { CheckCircle, Spinner, WarningCircle } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { Switch } from '@/components/ui/switch';
import { setClassNotesShared } from '@/services/class-notes';
import type { TeachSaveStatus } from './use-teach-sync';
import type { TeachUnit } from './teach-stage';

/**
 * Shown when the teacher ends the class: what was covered in this sitting and
 * whether this batch's students may see the class notes.
 *
 * Rendered inside the Teach container (not a portalled dialog) so it stays
 * visible while the container is in browser full screen.
 */
interface EndOfClassPanelProps {
    recordId: string;
    initiallyShared: boolean;
    batchName: string;
    /** What one unit of the lecture is called: a deck slide or a PDF page. */
    unit?: TeachUnit;
    /** 1-based, inclusive. */
    fromSlide: number;
    toSlide: number;
    totalSlides: number;
    status: TeachSaveStatus;
    onRetrySave: () => void;
    onKeepTeaching: () => void;
    onDone: () => void;
}

export function EndOfClassPanel({
    recordId,
    initiallyShared,
    batchName,
    unit = 'slide',
    fromSlide,
    toSlide,
    totalSlides,
    status,
    onRetrySave,
    onKeepTeaching,
    onDone,
}: EndOfClassPanelProps) {
    const { t } = useTranslation('classNotes');
    const [shared, setShared] = useState(initiallyShared);

    const share = useMutation({
        mutationFn: (next: boolean) => setClassNotesShared(recordId, next),
        // Show the saved value again if the change did not go through.
        onError: (_error, next) => setShared(!next),
    });

    const onShareChange = (next: boolean) => {
        setShared(next);
        share.mutate(next);
    };

    return (
        <div
            className="absolute inset-0 flex items-center justify-center bg-neutral-900/80 p-4"
            role="dialog"
            aria-modal="true"
            aria-labelledby="class-notes-end-heading"
        >
            <div className="flex w-full max-w-md flex-col gap-4 rounded-lg bg-white p-6 text-neutral-600 shadow-lg">
                <div className="flex flex-col gap-1">
                    <h2
                        id="class-notes-end-heading"
                        className="text-h3 font-semibold text-neutral-700"
                    >
                        {t('end.heading')}
                    </h2>
                    <p className="text-caption text-neutral-500">
                        {t('player.batch', { batch: batchName })}
                    </p>
                </div>

                <p className="text-body">
                    {fromSlide === toSlide
                        ? t(unit === 'page' ? 'end.coveredPage' : 'end.coveredOne', {
                              number: toSlide,
                              total: totalSlides,
                          })
                        : t(unit === 'page' ? 'end.coveredPages' : 'end.covered', {
                              from: fromSlide,
                              to: toSlide,
                              total: totalSlides,
                          })}
                </p>

                <div className="flex items-start justify-between gap-3 rounded-md border border-neutral-200 p-3">
                    <label htmlFor="class-notes-share" className="flex flex-col gap-1">
                        <span className="text-body font-semibold text-neutral-700">
                            {t('end.share')}
                        </span>
                        <span className="text-caption text-neutral-500">
                            {t(unit === 'page' ? 'end.shareHelpPage' : 'end.shareHelp')}
                        </span>
                    </label>
                    <Switch
                        id="class-notes-share"
                        checked={shared}
                        disabled={share.isPending}
                        onCheckedChange={onShareChange}
                    />
                </div>
                {share.isError && (
                    <p className="text-caption text-danger-600" role="alert">
                        {t('end.shareFailed')}
                    </p>
                )}

                <div
                    className="flex items-center gap-2 text-caption"
                    role="status"
                    aria-live="polite"
                >
                    {status === 'saved' && (
                        <>
                            <CheckCircle size={16} className="text-success-600" />
                            <span>{t('end.allSaved')}</span>
                        </>
                    )}
                    {status === 'saving' && (
                        <>
                            <Spinner size={16} className="animate-spin" />
                            <span>{t('end.saving')}</span>
                        </>
                    )}
                    {status === 'offline' && (
                        <>
                            <WarningCircle size={16} className="text-warning-600" />
                            <span className="flex-1">{t('end.unsaved')}</span>
                            <MyButton buttonType="text" scale="small" onClick={onRetrySave}>
                                {t('player.retry')}
                            </MyButton>
                        </>
                    )}
                </div>

                <div className="flex flex-wrap justify-end gap-2">
                    <MyButton buttonType="secondary" scale="medium" onClick={onKeepTeaching}>
                        {t('end.keepTeaching')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={status === 'saving'}
                        onClick={onDone}
                    >
                        {status === 'offline' ? t('end.closeAnyway') : t('end.done')}
                    </MyButton>
                </div>
            </div>
        </div>
    );
}

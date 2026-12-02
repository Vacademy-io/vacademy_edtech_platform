import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { cn } from '@/lib/utils';
import { listAnswerCopies } from '../-services/assessment-details-services';
import {
    AnswerCopyChoice,
    isAnswerCopiesDownloadRunning,
    runAnswerCopiesDownload,
} from '../-utils/download-answer-copies';
import { SelectedSubmissionsFilterInterface } from './AssessmentSubmissionsTab';

const CHOICES: AnswerCopyChoice[] = ['both', 'original', 'checked'];

const safeZipPart = (value: string) =>
    value
        .replace(/[\\/:*?"<>|]+/g, ' ')
        .replace(/\s+/g, '-')
        .replace(/^-+|-+$/g, '')
        .slice(0, 60);

interface AnswerCopiesExportDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    assessmentId: string;
    instituteId: string | undefined;
    /** The filter behind the rows on screen (tab + filters), not the filter bar's draft. */
    selectedFilter: SelectedSubmissionsFilterInterface;
    assessmentName?: string;
}

/**
 * Export → Answer copies (ZIP): every listed student's uploaded sheet and/or checked
 * copy in one zip. The server only lists file ids; the browser fetches and zips.
 */
export const AnswerCopiesExportDialog = ({
    open,
    onOpenChange,
    assessmentId,
    instituteId,
    selectedFilter,
    assessmentName,
}: AnswerCopiesExportDialogProps) => {
    const { t } = useTranslation('assessmentSubmissionsTab');
    const [choice, setChoice] = useState<AnswerCopyChoice>('both');
    const [isListing, setIsListing] = useState(false);

    const handleDownload = async () => {
        if (isAnswerCopiesDownloadRunning()) {
            toast.info(t('answerCopies.toasts.alreadyRunning'));
            return;
        }
        setIsListing(true);
        let items;
        try {
            items = await listAnswerCopies({ assessmentId, instituteId, filter: selectedFilter });
        } catch (error) {
            const reason = (error as { response?: { data?: { ex?: string } } })?.response?.data?.ex;
            toast.error(reason || t('answerCopies.toasts.listFailed'));
            return;
        } finally {
            setIsListing(false);
        }
        onOpenChange(false);
        const day = new Date().toISOString().slice(0, 10);
        const name = safeZipPart(assessmentName || '') || 'assessment';
        // Not awaited: the run lives at module scope with its own progress toast.
        void runAnswerCopiesDownload({
            items,
            choice,
            zipName: `answer-copies-${name}-${day}.zip`,
        });
    };

    return (
        <MyDialog
            open={open}
            onOpenChange={onOpenChange}
            heading={t('answerCopies.dialog.heading')}
            dialogWidth="max-w-lg"
        >
            <div className="flex flex-col gap-4">
                <p className="text-body text-neutral-600">{t('answerCopies.dialog.description')}</p>
                <div className="flex flex-col gap-2">
                    <p className="text-body font-medium text-neutral-800">
                        {t('answerCopies.dialog.choiceLabel')}
                    </p>
                    <RadioGroup
                        value={choice}
                        onValueChange={(v) => setChoice(v as AnswerCopyChoice)}
                        disabled={isListing}
                        className="flex flex-col gap-2"
                    >
                        {CHOICES.map((c) => (
                            <label
                                key={c}
                                htmlFor={`answer-copies-${c}`}
                                className={cn(
                                    'flex cursor-pointer items-start gap-2 rounded-md border p-3 transition-colors',
                                    choice === c
                                        ? 'border-primary-500 bg-primary-50'
                                        : 'border-neutral-200 hover:border-neutral-300'
                                )}
                            >
                                <RadioGroupItem
                                    id={`answer-copies-${c}`}
                                    value={c}
                                    className="mt-0.5"
                                />
                                <span className="flex flex-col">
                                    <span className="text-body font-medium text-neutral-800">
                                        {t(`answerCopies.dialog.choices.${c}.title`)}
                                    </span>
                                    <span className="text-caption text-neutral-500">
                                        {t(`answerCopies.dialog.choices.${c}.description`)}
                                    </span>
                                </span>
                            </label>
                        ))}
                    </RadioGroup>
                </div>
                <p className="text-caption text-neutral-500">{t('answerCopies.dialog.note')}</p>
                <div className="flex flex-wrap items-center justify-end gap-2">
                    <MyButton
                        type="button"
                        scale="medium"
                        buttonType="secondary"
                        disable={isListing}
                        onClick={() => onOpenChange(false)}
                    >
                        {t('answerCopies.dialog.cancel')}
                    </MyButton>
                    <MyButton
                        type="button"
                        scale="medium"
                        buttonType="primary"
                        disable={isListing}
                        onClick={handleDownload}
                    >
                        {isListing
                            ? t('answerCopies.dialog.preparing')
                            : t('answerCopies.dialog.download')}
                    </MyButton>
                </div>
            </div>
        </MyDialog>
    );
};

import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyDialog } from '@/components/design-system/dialog';
import {
    CopyModeChoice,
    DEFAULT_CHAPTER_COPY_MODE,
    type ChapterCopyMode,
} from '@/components/common/study-library/copy-move/copy-mode-choice';
import {
    CopyMoveDestinationPicker,
    type CopyMoveDestination,
} from '@/components/common/study-library/copy-move/copy-move-destination-picker';
import { useCopyChapter } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/-services/copy-move-chapter';

export interface CopyToTarget {
    /** 'chapter' copies one chapter; 'module' copies every chapter the module holds. */
    kind: 'chapter' | 'module';
    name: string;
    chapterIds: string[];
}

interface Props {
    target: CopyToTarget | null;
    onClose: () => void;
}

/**
 * "Copy to" for a chapter or a whole module. Both end up as chapter copies into
 * a destination module in another course/batch, either:
 *  - separate: new chapter and slide rows, edited on their own (the default), or
 *  - linked: the SAME chapter (and its slides), so a change shows in both places.
 */
export const CopyToDestinationDialog = ({ target, onClose }: Props) => {
    const { t } = useTranslation('courseStructure');
    const copyChapter = useCopyChapter();
    const [isSubmitting, setIsSubmitting] = useState(false);
    const [mode, setMode] = useState<ChapterCopyMode>(DEFAULT_CHAPTER_COPY_MODE);

    const handleSubmit = async (destinations: CopyMoveDestination[]) => {
        if (!target || target.chapterIds.length === 0) {
            toast.error(t('copyDialog.noChapters'));
            return;
        }
        setIsSubmitting(true);
        const failed: CopyMoveDestination[] = [];
        // Sequential: the backend assigns the next chapter order per batch, so
        // parallel copies into the same batch would race on it.
        for (const destination of destinations) {
            try {
                for (const chapterId of target.chapterIds) {
                    await copyChapter.mutateAsync({
                        packageSessionId: destination.packageSessionId,
                        moduleId: destination.moduleId,
                        chapterId,
                        independent: mode === 'separate',
                    });
                }
            } catch {
                failed.push(destination);
            }
        }
        setIsSubmitting(false);

        const done = destinations.length - failed.length;
        if (failed.length === 0) {
            toast.success(t('copyDialog.success'));
            onClose();
            return;
        }
        if (done === 0) {
            toast.error(t('copyDialog.failed'));
        } else {
            toast.warning(t('copyDialog.partial', { done, total: destinations.length }));
        }
        // Narrow the picker to the failed places so a retry cannot double-copy.
        return failed;
    };

    return (
        <MyDialog
            heading={
                target
                    ? t(
                          target.kind === 'module'
                              ? 'copyDialog.moduleHeading'
                              : 'copyDialog.chapterHeading',
                          { name: target.name }
                      )
                    : ''
            }
            dialogWidth="max-w-2xl"
            open={!!target}
            onOpenChange={(open) => {
                if (!open) {
                    setMode(DEFAULT_CHAPTER_COPY_MODE);
                    onClose();
                }
            }}
        >
            <CopyModeChoice value={mode} onChange={setMode} disabled={isSubmitting} />
            <CopyMoveDestinationPicker
                leaf="module"
                submitLabel={t('copyDialog.submit')}
                busyLabel={t('copyDialog.busy')}
                isSubmitting={isSubmitting}
                onSubmit={handleSubmit}
            />
        </MyDialog>
    );
};

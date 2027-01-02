import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { MyDialog } from '@/components/design-system/dialog';
import {
    CopyMoveDestinationPicker,
    type CopyMoveDestination,
    type CopyMovePlacement,
} from '@/components/common/study-library/copy-move/copy-move-destination-picker';
import { libraryErrorMessage } from '../../-services/question-library-services';
import {
    addMaterialsToChapter,
    prepareMaterials,
    toDeliveryItem,
} from '../../-services/content-library-services';

interface Props {
    /** Null keeps the dialog closed. */
    ids: string[] | null;
    instituteId: string;
    onClose: () => void;
    onAdded: () => void;
}

/** Puts the picked items into one or more chapters, with the same picker as "Copy to". */
export const AddToChapterDialog = ({ ids, instituteId, onClose, onAdded }: Props) => {
    const { t } = useTranslation('assessmentQuestionLibrary');
    const queryClient = useQueryClient();
    const [busy, setBusy] = useState(false);

    const add = async (destinations: CopyMoveDestination[], placement: CopyMovePlacement) => {
        if (!ids?.length) return;
        setBusy(true);
        const failed: CopyMoveDestination[] = [];
        let message = '';
        try {
            const ready = await prepareMaterials(instituteId, ids);
            const items = ids.flatMap((id) => {
                const material = ready.get(id);
                return material ? [toDeliveryItem(material)] : [];
            });
            for (const destination of destinations) {
                try {
                    await addMaterialsToChapter(instituteId, {
                        package_session_id: destination.packageSessionId,
                        chapter_id: destination.chapterId,
                        publish: placement.slideStatus === 'PUBLISHED',
                        at_top: placement.position === 'TOP',
                        items,
                    });
                } catch (error) {
                    message = libraryErrorMessage(error, t('materials.add.failed'));
                    failed.push(destination);
                }
            }
        } catch (error) {
            toast.error(libraryErrorMessage(error, t('materials.add.failed')));
            return destinations;
        } finally {
            setBusy(false);
        }
        void queryClient.invalidateQueries({ queryKey: ['slides'] });
        void queryClient.invalidateQueries({ queryKey: ['GET_MODULES_WITH_CHAPTERS'] });
        if (failed.length) {
            toast.error(message);
            return failed;
        }
        toast.success(t('materials.add.done', { count: ids.length }));
        onAdded();
        return undefined;
    };

    return (
        <MyDialog
            heading={t('materials.add.title', { count: ids?.length ?? 0 })}
            open={!!ids}
            onOpenChange={(value) => !value && !busy && onClose()}
            dialogWidth="max-w-2xl"
        >
            <CopyMoveDestinationPicker
                leaf="chapter"
                showPlacementOptions
                submitLabel={t('materials.add.submit')}
                busyLabel={t('materials.add.busy')}
                isSubmitting={busy}
                note={t('materials.add.note')}
                onSubmit={add}
            />
        </MyDialog>
    );
};

import { useTranslation } from 'react-i18next';
import { EmptyState } from '@/components/design-system/empty-state';

/**
 * The All tab of one folder (or of "Not in a folder") when it holds no paper and no filter
 * is set. Replaces the "No question papers yet" first-paper screen there: the bank is not
 * empty, only this folder is. In a "choose saved paper" picker (`picker`) papers cannot be
 * moved, so the hint points to the Questions Banks and Papers page instead.
 */
export const PaperFolderEmptyState = ({
    unfiled,
    picker = false,
}: {
    unfiled: boolean;
    picker?: boolean;
}) => {
    const { t } = useTranslation('questionPaperFolders');
    const folderHint = picker ? t('picker.folderEmptyHint') : t('banner.folderEmptyHint');
    return (
        <EmptyState
            compact={picker}
            title={unfiled ? t('banner.unfiledEmptyTitle') : t('banner.folderEmptyTitle')}
            description={unfiled ? t('banner.unfiledEmptyHint') : folderHint}
        />
    );
};

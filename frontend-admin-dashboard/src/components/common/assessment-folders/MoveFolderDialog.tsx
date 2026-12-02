import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { FolderSimple } from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { reportApiError } from '@/lib/report-api-error';
import {
    AssessmentFolder,
    AssessmentFolderTree,
    folderPathLabel,
    moveAssessmentFolder,
    useInvalidateAssessmentFolders,
} from '@/services/assessment-folders';
import { FolderOption } from './MoveToFolderDialog';
import { FolderThumb } from './FolderThumb';

/** Value of the "Top level" choice. */
const TOP_LEVEL = '__top__';

/**
 * Moves a folder, with its tests and subfolders, into another folder or back to the top
 * level. The folder itself and its own subfolders cannot be picked (that would be a loop).
 */
export const MoveFolderDialog = ({
    folder,
    tree,
    onOpenChange,
    onDone,
}: {
    /** The folder to move; null = closed. */
    folder: AssessmentFolder | null;
    tree: AssessmentFolderTree;
    onOpenChange: (open: boolean) => void;
    onDone?: (parentId: string | null) => void;
}) => {
    const { t } = useTranslation('assessmentFolders');
    const invalidate = useInvalidateAssessmentFolders();
    const currentParent = folder ? tree.parentOf(folder.id) ?? TOP_LEVEL : TOP_LEVEL;
    const [selected, setSelected] = useState<string>(currentParent);
    const [saving, setSaving] = useState(false);

    useEffect(() => {
        if (folder) setSelected(currentParent);
    }, [folder, currentParent]);

    const blocked = folder ? tree.descendantsOf(folder.id) : new Set<string>();
    const options = folder
        ? tree.flat.filter(({ folder: f }) => f.id !== folder.id && !blocked.has(f.id))
        : [];

    const handleMove = async () => {
        if (!folder) return;
        if (selected === currentParent) {
            onOpenChange(false);
            return;
        }
        const parentId = selected === TOP_LEVEL ? null : selected;
        setSaving(true);
        try {
            await moveAssessmentFolder(folder.id, parentId);
            await invalidate();
            toast.success(
                parentId
                    ? t('toast.folderMoved', { name: tree.byId[parentId]?.name ?? '' })
                    : t('toast.folderMovedTop')
            );
            onOpenChange(false);
            onDone?.(parentId);
        } catch (error) {
            reportApiError(error, {
                feature: 'assessment-folders',
                fallbackMessage: t('toast.error'),
            });
        } finally {
            setSaving(false);
        }
    };

    return (
        <MyDialog
            open={!!folder}
            onOpenChange={onOpenChange}
            heading={t('moveFolder.title')}
            dialogWidth="max-w-lg"
            footer={
                <div className="flex w-full justify-end gap-2">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => onOpenChange(false)}
                    >
                        {t('form.cancel')}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        disable={saving || selected === currentParent}
                        onClick={handleMove}
                    >
                        {saving ? t('form.saving') : t('move.move')}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-3">
                {folder ? (
                    <p className="text-sm text-neutral-600">
                        {t('moveFolder.hint', { name: folder.name })}
                    </p>
                ) : null}
                <div
                    role="radiogroup"
                    aria-label={t('moveFolder.title')}
                    className="flex max-h-80 flex-col gap-1 overflow-y-auto"
                >
                    <FolderOption
                        selected={selected === TOP_LEVEL}
                        onSelect={() => setSelected(TOP_LEVEL)}
                        title={t('moveFolder.topLevel')}
                        subtitle={t('moveFolder.topLevelHint')}
                        badge={currentParent === TOP_LEVEL ? t('move.current') : undefined}
                        icon={
                            <span className="flex size-9 shrink-0 items-center justify-center rounded-md bg-neutral-100 text-neutral-500">
                                <FolderSimple size={18} />
                            </span>
                        }
                    />
                    {options.map(({ folder: option, depth }) => (
                        <FolderOption
                            key={option.id}
                            depth={depth}
                            selected={selected === option.id}
                            onSelect={() => setSelected(option.id)}
                            title={option.name}
                            subtitle={depth > 0 ? folderPathLabel(tree, option.id) : undefined}
                            badge={
                                option.id === currentParent
                                    ? t('move.current')
                                    : option.status === 'HIDDEN'
                                      ? t('rail.hidden')
                                      : undefined
                            }
                            icon={<FolderThumb imageUrl={option.image_url} />}
                        />
                    ))}
                </div>
            </div>
        </MyDialog>
    );
};

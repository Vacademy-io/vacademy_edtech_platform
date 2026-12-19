import { useState } from 'react';
import { Check, PencilSimple, Plus, Trash, X } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import {
    AlertDialog,
    AlertDialogAction,
    AlertDialogCancel,
    AlertDialogContent,
    AlertDialogDescription,
    AlertDialogFooter,
    AlertDialogHeader,
    AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { cn } from '@/lib/utils';
import { formatDateTime } from '@/lib/formatters';
import type { ClassBoardItem } from '@/services/class-board';

/**
 * The batch's boards, most recently edited first: open one, make a new one,
 * rename, or delete (asked twice).
 */
interface BoardsDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    boards: readonly ClassBoardItem[];
    currentId: string;
    busy: boolean;
    onOpenBoard: (id: string) => void;
    onCreate: () => void;
    onRename: (id: string, name: string) => Promise<void>;
    onDelete: (id: string) => Promise<void>;
}

const NAME_MAX = 200;

export function BoardsDialog({
    open,
    onOpenChange,
    boards,
    currentId,
    busy,
    onOpenBoard,
    onCreate,
    onRename,
    onDelete,
}: BoardsDialogProps) {
    const { t } = useTranslation('classBoard');
    const [renaming, setRenaming] = useState<string | null>(null);
    const [draft, setDraft] = useState('');
    const [deleting, setDeleting] = useState<ClassBoardItem | null>(null);

    const startRename = (board: ClassBoardItem) => {
        setRenaming(board.id);
        setDraft(board.name);
    };
    const commitRename = async () => {
        const name = draft.trim();
        if (!renaming || !name) return;
        await onRename(renaming, name.slice(0, NAME_MAX));
        setRenaming(null);
    };

    return (
        <>
            <MyDialog
                heading={t('boards.heading')}
                open={open}
                onOpenChange={(next) => {
                    if (!next) setRenaming(null);
                    onOpenChange(next);
                }}
                dialogWidth="max-w-lg"
                footer={
                    <div className="flex w-full justify-end">
                        <MyButton
                            type="button"
                            buttonType="primary"
                            scale="large"
                            className="h-11 sm:min-w-0"
                            disable={busy}
                            onClick={onCreate}
                            data-testid="board-new"
                        >
                            <Plus size={18} />
                            {t('boards.new')}
                        </MyButton>
                    </div>
                }
            >
                <ul className="flex flex-col gap-2" data-testid="board-list">
                    {boards.map((board) => {
                        const current = board.id === currentId;
                        if (renaming === board.id) {
                            return (
                                <li key={board.id} className="flex items-center gap-2">
                                    <MyInput
                                        inputType="text"
                                        inputPlaceholder={t('boards.namePlaceholder')}
                                        input={draft}
                                        onChangeFunction={(event) => setDraft(event.target.value)}
                                        onKeyDown={(event) => {
                                            if (event.key === 'Enter') void commitRename();
                                            if (event.key === 'Escape') setRenaming(null);
                                        }}
                                        size="large"
                                        className="h-11 w-full sm:w-full"
                                        maxLength={NAME_MAX}
                                        autoFocus
                                        aria-label={t('boards.namePlaceholder')}
                                        data-testid="board-rename-input"
                                    />
                                    <MyButton
                                        type="button"
                                        buttonType="primary"
                                        layoutVariant="icon"
                                        scale="large"
                                        className="size-11 shrink-0"
                                        aria-label={t('boards.saveName')}
                                        title={t('boards.saveName')}
                                        disable={busy || !draft.trim()}
                                        onAsyncClick={commitRename}
                                        data-testid="board-rename-save"
                                    >
                                        <Check size={20} />
                                    </MyButton>
                                    <MyButton
                                        type="button"
                                        buttonType="secondary"
                                        layoutVariant="icon"
                                        scale="large"
                                        className="size-11 shrink-0"
                                        aria-label={t('boards.cancel')}
                                        title={t('boards.cancel')}
                                        onClick={() => setRenaming(null)}
                                    >
                                        <X size={20} />
                                    </MyButton>
                                </li>
                            );
                        }
                        return (
                            <li
                                key={board.id}
                                className={cn(
                                    'flex items-center gap-2 rounded-lg border p-2',
                                    current
                                        ? 'border-primary-300 bg-primary-50'
                                        : 'border-neutral-200'
                                )}
                            >
                                <MyButton
                                    type="button"
                                    buttonType="text"
                                    scale="large"
                                    className="h-auto min-h-11 min-w-0 flex-1 flex-col items-start justify-center gap-0 whitespace-normal px-2 py-1 text-start sm:min-w-0"
                                    disable={busy}
                                    onClick={() => onOpenBoard(board.id)}
                                    data-testid={`board-open-${board.id}`}
                                >
                                    <span className="w-full break-words text-body font-semibold text-neutral-700">
                                        {board.name}
                                    </span>
                                    <span className="w-full text-caption text-neutral-500">
                                        {current
                                            ? t('boards.current')
                                            : board.updated_at
                                              ? t('boards.updated', {
                                                    date: formatDateTime(board.updated_at),
                                                })
                                              : ''}
                                    </span>
                                </MyButton>
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    layoutVariant="icon"
                                    scale="large"
                                    className="size-11 shrink-0"
                                    aria-label={t('boards.rename')}
                                    title={t('boards.rename')}
                                    disable={busy}
                                    onClick={() => startRename(board)}
                                    data-testid={`board-rename-${board.id}`}
                                >
                                    <PencilSimple size={20} />
                                </MyButton>
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    layoutVariant="icon"
                                    scale="large"
                                    className="size-11 shrink-0"
                                    aria-label={t('boards.delete')}
                                    title={t('boards.delete')}
                                    disable={busy}
                                    onClick={() => setDeleting(board)}
                                    data-testid={`board-delete-${board.id}`}
                                >
                                    <Trash size={20} className="text-danger-600" />
                                </MyButton>
                            </li>
                        );
                    })}
                </ul>
            </MyDialog>

            <AlertDialog
                open={deleting !== null}
                onOpenChange={(next) => {
                    if (!next) setDeleting(null);
                }}
            >
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>{t('boards.deleteTitle')}</AlertDialogTitle>
                        <AlertDialogDescription>
                            {t('boards.deleteBody', { name: deleting?.name ?? '' })}
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{t('boards.cancel')}</AlertDialogCancel>
                        <AlertDialogAction
                            className="bg-danger-600 text-neutral-50 hover:bg-danger-500"
                            data-testid="board-delete-confirm"
                            onClick={() => {
                                const target = deleting;
                                setDeleting(null);
                                if (target) void onDelete(target.id);
                            }}
                        >
                            {t('boards.deleteConfirm')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </>
    );
}

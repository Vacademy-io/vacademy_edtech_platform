import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { UsersThree } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import {
    AlertDialog,
    AlertDialogCancel,
    AlertDialogContent,
    AlertDialogDescription,
    AlertDialogFooter,
    AlertDialogHeader,
    AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { cn } from '@/lib/utils';
import {
    BatchCopyResult,
    useBatchSharing,
    useMakeBatchOwn,
    useMakeChapterOwn,
} from './batch-content-service';

const term = (content: ContentTerms, system: SystemTerms) =>
    getTerminology(content, system).toLocaleLowerCase();

const ConfirmCopyDialog = ({
    open,
    onOpenChange,
    title,
    body,
    confirmLabel,
    cancelLabel,
    pending,
    onConfirm,
}: {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    title: string;
    body: string;
    confirmLabel: string;
    cancelLabel: string;
    pending: boolean;
    onConfirm: () => void;
}) => (
    <AlertDialog open={open} onOpenChange={onOpenChange}>
        <AlertDialogContent>
            <AlertDialogHeader>
                <AlertDialogTitle>{title}</AlertDialogTitle>
                <AlertDialogDescription>{body}</AlertDialogDescription>
            </AlertDialogHeader>
            <AlertDialogFooter>
                <AlertDialogCancel disabled={pending}>{cancelLabel}</AlertDialogCancel>
                <MyButton buttonType="primary" scale="medium" disable={pending} onClick={onConfirm}>
                    {confirmLabel}
                </MyButton>
            </AlertDialogFooter>
        </AlertDialogContent>
    </AlertDialog>
);

/**
 * Shown where slides are added: the chapter is linked to several batches, so anything added
 * here appears in all of them. Offers to give this batch its own copy (copy-on-write).
 * Renders nothing when the chapter belongs to this batch only.
 */
export const SharedChapterNotice = ({
    packageSessionId,
    chapterId,
    canEdit,
    onCopied,
    className,
}: {
    packageSessionId: string;
    chapterId: string;
    canEdit: boolean;
    /** Called with the new ids so the caller can open this batch's copy. */
    onCopied?: (result: BatchCopyResult) => void;
    className?: string;
}) => {
    const { t } = useTranslation('batchContent');
    const [confirmOpen, setConfirmOpen] = useState(false);
    const sharing = useBatchSharing(packageSessionId, chapterId, !!chapterId);
    const makeOwn = useMakeChapterOwn();
    const others = Math.max(0, (sharing.data?.chapter_batches ?? 0) - 1);
    if (!packageSessionId || !chapterId || others === 0) return null;
    const chapter = term(ContentTerms.Chapters, SystemTerms.Chapters);

    const confirm = () =>
        makeOwn.mutate(
            { packageSessionId, chapterId },
            {
                onSuccess: (result) => {
                    setConfirmOpen(false);
                    toast.success(t('chapterNotice.done'));
                    onCopied?.(result);
                },
                onError: () => toast.error(t('chapterNotice.failed')),
            }
        );

    return (
        <div
            className={cn(
                'flex flex-col gap-2 rounded-md border border-warning-200 bg-warning-50 p-3',
                className
            )}
            data-shared-chapter-notice
        >
            <div className="flex items-start gap-2">
                <UsersThree size={18} className="mt-0.5 shrink-0 text-warning-600" />
                <div className="flex min-w-0 flex-col gap-1">
                    <span className="text-caption font-semibold text-warning-700">
                        {t('chapterNotice.title', { count: others })}
                    </span>
                    <span
                        className="text-caption text-warning-700"
                        title={(sharing.data?.chapter_other_batch_names ?? []).join(', ')}
                    >
                        {t('chapterNotice.body', { chapter })}
                    </span>
                </div>
            </div>
            {canEdit && (
                <MyButton
                    buttonType="secondary"
                    scale="small"
                    className="w-full"
                    onClick={() => setConfirmOpen(true)}
                >
                    {t('chapterNotice.makeOwn')}
                </MyButton>
            )}
            <ConfirmCopyDialog
                open={confirmOpen}
                onOpenChange={setConfirmOpen}
                title={t('chapterNotice.confirmTitle')}
                body={t('chapterNotice.confirmBody', { chapter, count: others })}
                confirmLabel={t('chapterNotice.confirm')}
                cancelLabel={t('chapterNotice.cancel')}
                pending={makeOwn.isPending}
                onConfirm={confirm}
            />
        </div>
    );
};

/**
 * Shown above the course content tree when this batch shares its subjects / chapters with other
 * batches: modules (and, in 2-level courses, files) added here would appear there too.
 * Renders nothing for a batch that owns all its content.
 */
export const SharedBatchNotice = ({
    packageSessionId,
    canEdit,
    onCopied,
}: {
    packageSessionId: string;
    canEdit: boolean;
    onCopied?: (result: BatchCopyResult) => void;
}) => {
    const { t } = useTranslation('batchContent');
    const [confirmOpen, setConfirmOpen] = useState(false);
    const sharing = useBatchSharing(packageSessionId);
    const makeOwn = useMakeBatchOwn();
    const others = sharing.data?.other_batches ?? 0;
    if (!packageSessionId || others === 0) return null;

    const confirm = () =>
        makeOwn.mutate(
            { packageSessionId },
            {
                onSuccess: (result) => {
                    setConfirmOpen(false);
                    toast.success(t('batchNotice.done'));
                    onCopied?.(result);
                },
                onError: () => toast.error(t('batchNotice.failed')),
            }
        );

    return (
        <div
            className="flex flex-col gap-3 rounded-md border border-warning-200 bg-warning-50 p-3 sm:flex-row sm:items-center sm:justify-between"
            data-shared-batch-notice
        >
            <div className="flex items-start gap-2">
                <UsersThree size={18} className="mt-0.5 shrink-0 text-warning-600" />
                <div className="flex min-w-0 flex-col gap-1">
                    <span className="text-body font-semibold text-warning-700">
                        {t('batchNotice.title', { count: others })}
                    </span>
                    <span className="text-caption text-warning-700">
                        {t('batchNotice.body', {
                            modules: getTerminology(ContentTerms.Modules, SystemTerms.Modules),
                        })}
                    </span>
                </div>
            </div>
            {canEdit && (
                <MyButton
                    buttonType="secondary"
                    scale="small"
                    className="shrink-0"
                    onClick={() => setConfirmOpen(true)}
                >
                    {t('batchNotice.makeOwn')}
                </MyButton>
            )}
            <ConfirmCopyDialog
                open={confirmOpen}
                onOpenChange={setConfirmOpen}
                title={t('batchNotice.confirmTitle')}
                body={t('batchNotice.confirmBody', {
                    subject: term(ContentTerms.Subjects, SystemTerms.Subjects),
                    module: term(ContentTerms.Modules, SystemTerms.Modules),
                    chapter: term(ContentTerms.Chapters, SystemTerms.Chapters),
                })}
                confirmLabel={t('batchNotice.confirm')}
                cancelLabel={t('batchNotice.cancel')}
                pending={makeOwn.isPending}
                onConfirm={confirm}
            />
        </div>
    );
};

/**
 * One line inside the rename / delete dialogs of a subject or module: when this batch shares its
 * subjects with other batches, the change applies to all of them (modules belong to the subject,
 * which has no batch of its own). Renders nothing otherwise.
 */
export const SharedStructureWarning = ({ packageSessionId }: { packageSessionId: string }) => {
    const { t } = useTranslation('batchContent');
    const sharing = useBatchSharing(packageSessionId);
    const others = sharing.data?.other_batches ?? 0;
    if (!packageSessionId || !sharing.data || sharing.data.shared_subjects === 0 || others === 0) {
        return null;
    }
    return (
        <p
            className="rounded-md border border-warning-200 bg-warning-50 p-2 text-caption text-warning-700"
            data-shared-structure-warning
        >
            {t('structureWarning', {
                count: others,
                module: term(ContentTerms.Modules, SystemTerms.Modules),
            })}
        </p>
    );
};

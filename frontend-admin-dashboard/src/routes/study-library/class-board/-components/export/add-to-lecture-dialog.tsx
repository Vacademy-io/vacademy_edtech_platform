import { useEffect, useMemo, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { isAxiosError } from 'axios';
import { Lightning, Spinner } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { getBackendErrorBody } from '@/lib/report-api-error';
import { wasContentScopeRefusal } from '@/services/content-scope';
import { copySlideToLecture } from '@/services/class-board';
import { moduleLabel, offeredLastLecture } from '@/components/common/class-board/board-lectures';
import type { LastLecture } from '@/components/common/class-board/board-lectures';
import { lookUpLecture, useBoardLectures } from '../use-board-lectures';
import type { BoardBatchRef } from '../use-board-library';
import type { SavedLecturePlace } from './save-to-lecture-dialog';
import { useLastLecture } from './use-last-lecture';

/**
 * "Add to a lecture…": a slide that is on the board (or listed in the drawer)
 * is copied into a lecture of the BOARD's batch, as a new slide — with the
 * platform's own copy-slide call. The lecture last used is one tap away.
 * Nothing on the board changes.
 */
export interface AddToLectureSource {
    slideId: string;
    /** The lecture the slide is in now. */
    chapterId: string;
    title: string;
    /** The course + batch the slide is in (the board's own, or another one). */
    from: BoardBatchRef;
}

interface AddToLectureDialogProps {
    source: AddToLectureSource | null;
    onClose: () => void;
    /** The board's batch: where the copy goes. */
    batch: BoardBatchRef | null;
    onOpenLecture: (place: SavedLecturePlace) => void;
}

export function AddToLectureDialog({
    source,
    onClose,
    batch,
    onOpenLecture,
}: AddToLectureDialogProps) {
    const { t } = useTranslation('classBoard');
    const queryClient = useQueryClient();
    const open = source !== null;
    const lectures = useBoardLectures(batch, open);
    const { last, remember } = useLastLecture(batch?.packageSessionId ?? '', open);
    const [moduleId, setModuleId] = useState('');
    const [chapterId, setChapterId] = useState('');
    const [busy, setBusy] = useState(false);

    useEffect(() => {
        if (!open) return;
        setModuleId('');
        setChapterId('');
        setBusy(false);
    }, [open, source?.slideId]);

    const modules = useMemo(
        () => lectures.modules.filter((item) => item.lectures.length > 0),
        [lectures.modules]
    );
    // Only while it is still a lecture this user may write into.
    const quick = useMemo(() => offeredLastLecture(last, modules), [last, modules]);
    const module = modules.find((item) => item.moduleId === moduleId) ?? modules[0];
    const lecture =
        module?.lectures.find((item) => item.chapterId === chapterId) ?? module?.lectures[0];

    const fail = (error: unknown) => {
        // A refusal for a restricted teacher was already shown with the server's own words.
        if (wasContentScopeRefusal(error)) return;
        const body = getBackendErrorBody(error);
        const message = body?.message || body?.ex;
        if (typeof message === 'string' && message.trim()) {
            toast.error(message);
            return;
        }
        const refused = isAxiosError(error) && error.response?.status === 403;
        toast.error(t(refused ? 'add.refused' : 'add.failed'));
    };

    const add = async (target: LastLecture) => {
        if (!source || !batch || busy) return;
        setBusy(true);
        try {
            // Content placed from another course by someone else may sit in a
            // batch this user cannot read: say that, not "not found".
            const foreign = source.from.packageSessionId !== batch.packageSessionId;
            let found;
            try {
                found = await lookUpLecture(queryClient, source.from, source.chapterId);
            } catch (error) {
                const status = isAxiosError(error) ? error.response?.status : undefined;
                if (foreign && (status === 401 || status === 403)) {
                    toast.error(t('add.sourceNoAccess'));
                    return;
                }
                throw error;
            }
            const from = found.place;
            if (!from) {
                toast.error(
                    t(foreign && found.nothingToRead ? 'add.sourceNoAccess' : 'add.sourceNotFound')
                );
                return;
            }
            await copySlideToLecture(
                source.slideId,
                {
                    chapterId: source.chapterId,
                    moduleId: from.moduleId,
                    subjectId: from.subjectId,
                    packageSessionId: source.from.packageSessionId,
                },
                {
                    chapterId: target.chapterId,
                    moduleId: target.moduleId,
                    subjectId: target.subjectId,
                    packageSessionId: batch.packageSessionId,
                }
            );
            remember(target);
            void queryClient.invalidateQueries({ queryKey: ['slides'] });
            void queryClient.invalidateQueries({ queryKey: ['CLASS_BOARD_LIBRARY', 'slides'] });
            void queryClient.invalidateQueries({ queryKey: ['CLASS_BOARD_SLIDES'] });
            const lectureName = target.name || t('save2.unnamedLecture');
            toast.success(
                t('add.done', { title: source.title || t('type.other'), lecture: lectureName }),
                {
                    action: {
                        label: t('save2.openLecture'),
                        onClick: () =>
                            onOpenLecture({
                                subjectId: target.subjectId,
                                moduleId: target.moduleId,
                                chapterId: target.chapterId,
                                // The copy's own id is not returned: the lecture opens on its first slide.
                                slideId: '',
                            }),
                    },
                }
            );
            onClose();
        } catch (error) {
            fail(error);
        } finally {
            setBusy(false);
        }
    };

    const selectClass = 'h-11 w-full';
    return (
        <MyDialog
            heading={t('add.heading')}
            open={open}
            onOpenChange={(next) => {
                if (!next && !busy) onClose();
            }}
            dialogWidth="max-w-lg"
            footer={
                <div className="flex w-full flex-wrap justify-end gap-2">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="large"
                        className="h-11 sm:min-w-0"
                        disable={busy}
                        onClick={onClose}
                    >
                        {t('boards.cancel')}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType={quick ? 'secondary' : 'primary'}
                        scale="large"
                        className="h-11 sm:min-w-0"
                        disable={busy || !module || !lecture}
                        onClick={() =>
                            module &&
                            lecture &&
                            void add({
                                chapterId: lecture.chapterId,
                                moduleId: module.moduleId,
                                subjectId: module.subjectId,
                                name: lecture.name,
                            })
                        }
                        data-testid="add-lecture-add"
                    >
                        {busy && <Spinner size={18} className="animate-spin" />}
                        {t('add.add')}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-4" data-testid="add-lecture-form">
                <p className="text-body text-neutral-700">
                    {t('add.help', { title: source?.title || t('type.other') })}
                </p>

                {quick && (
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="large"
                        className="h-12 w-full gap-2 whitespace-normal sm:min-w-0"
                        disable={busy}
                        onClick={() => void add(quick)}
                        data-testid="add-lecture-quick"
                    >
                        <Lightning size={20} className="shrink-0" />
                        <span className="min-w-0 truncate">
                            {t('add.quick', { lecture: quick.name || t('save2.unnamedLecture') })}
                        </span>
                    </MyButton>
                )}

                {lectures.loading && (
                    <div
                        className="flex items-center gap-2 text-caption text-neutral-500"
                        role="status"
                    >
                        <Spinner size={18} className="animate-spin" />
                        {t('drawer.loading')}
                    </div>
                )}
                {lectures.failed && (
                    <div className="flex items-center gap-2 text-caption text-danger-600">
                        {t('drawer.error')}
                        <MyButton
                            type="button"
                            buttonType="text"
                            scale="small"
                            onClick={lectures.refetch}
                        >
                            {t('drawer.retry')}
                        </MyButton>
                    </div>
                )}
                {!lectures.loading && !lectures.failed && modules.length === 0 && (
                    <p className="text-body text-neutral-600" data-testid="add-lecture-nowhere">
                        {t(lectures.restricted ? 'add.nowhereRestricted' : 'save2.nowhere')}
                    </p>
                )}

                {modules.length > 0 && (
                    <>
                        {quick && (
                            <p className="text-caption font-semibold text-neutral-500">
                                {t('add.orChoose')}
                            </p>
                        )}
                        {lectures.restricted && (
                            <p className="text-caption text-neutral-500">
                                {t('add.restrictedHelp')}
                            </p>
                        )}
                        <div className="flex flex-col gap-1">
                            <span className="text-caption font-semibold text-neutral-600">
                                {t('save2.module')}
                            </span>
                            <Select
                                value={module?.moduleId ?? ''}
                                onValueChange={(value) => {
                                    setModuleId(value);
                                    setChapterId('');
                                }}
                            >
                                <SelectTrigger
                                    aria-label={t('save2.module')}
                                    className={selectClass}
                                    data-testid="add-lecture-module"
                                >
                                    <SelectValue placeholder={t('save2.module')} />
                                </SelectTrigger>
                                <SelectContent>
                                    {modules.map((item) => (
                                        <SelectItem key={item.moduleId} value={item.moduleId}>
                                            {moduleLabel(item, t('drawer.unnamedModule'))}
                                        </SelectItem>
                                    ))}
                                </SelectContent>
                            </Select>
                        </div>
                        <div className="flex flex-col gap-1">
                            <span className="text-caption font-semibold text-neutral-600">
                                {t('save2.lecture')}
                            </span>
                            <Select value={lecture?.chapterId ?? ''} onValueChange={setChapterId}>
                                <SelectTrigger
                                    aria-label={t('save2.lecture')}
                                    className={selectClass}
                                    data-testid="add-lecture-lecture"
                                >
                                    <SelectValue placeholder={t('save2.lecture')} />
                                </SelectTrigger>
                                <SelectContent>
                                    {(module?.lectures ?? []).map((item) => (
                                        <SelectItem key={item.chapterId} value={item.chapterId}>
                                            {item.name || t('save2.unnamedLecture')}
                                        </SelectItem>
                                    ))}
                                </SelectContent>
                            </Select>
                        </div>
                    </>
                )}
            </div>
        </MyDialog>
    );
}

import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, Spinner, WarningCircle } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { useInstituteQuery } from '@/services/student-list-section/getInstituteDetails';
import {
    classBoardQueryKey,
    classBoardsQueryKey,
    createClassBoard,
    deleteClassBoard,
    fetchClassBoard,
    fetchClassBoards,
    saveClassBoardScene,
    updateClassBoard,
} from '@/services/class-board';
import type { ClassBoardItem } from '@/services/class-board';
import { teachBatchLabel } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-components/teach/teach-batches';
import type { TeachBatch } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-components/teach/teach-batches';
import type { BoardEmbedData } from '@/components/common/class-board/board-scene';
import { sourceReachable } from '@/components/common/class-board/board-sources';
import { useContentScope } from '@/services/content-scope';
import { BoardBatchContext } from './board-context';
import { BoardWorkspace } from './board-workspace';
import { lookUpLecturePlace } from './use-board-lectures';
import type { BoardBatchRef } from './use-board-library';

/**
 * The class board for one batch: finds the board to open (the one in the URL,
 * else the most recently edited, else a first "Board 1"), loads it and hands
 * it to the workspace. Also owns the board list and its changes.
 *
 * Seams for later phases: `boardId` is a plain URL parameter (Teach mode can
 * link straight to a board); a placed lecture carries slide_id + chapter_id
 * (enough to open Teach on it, or to send a board into that lecture).
 */
interface ClassBoardScreenProps {
    packageSessionId: string;
    boardId: string | null;
    onOpenBoard: (id: string, replace: boolean) => void;
    onBack: () => void;
    /** Open the slides page on a lecture; `teach` also starts Teach mode there and returns to this board. */
    onOpenSlide: (place: LecturePlace, teach: { boardId: string } | null) => void;
    /** Open the slides page on a slide in a new tab (the board stays open). False when the browser refused. */
    onOpenSlideInTab: (place: LecturePlace) => boolean;
}

export interface LecturePlace {
    courseId: string;
    levelId: string;
    sessionId: string;
    subjectId: string;
    moduleId: string;
    chapterId: string;
    slideId: string;
}

export function ClassBoardScreen({
    packageSessionId,
    boardId,
    onOpenBoard,
    onBack,
    onOpenSlide,
    onOpenSlideInTab,
}: ClassBoardScreenProps) {
    // `ready`: the first board's name must not be created before its wording has loaded.
    const { t, ready } = useTranslation('classBoard', { useSuspense: false });
    const queryClient = useQueryClient();
    const instituteId = getCurrentInstituteId() || '';
    const institute = useQuery(useInstituteQuery());
    const scope = useContentScope();
    const [busy, setBusy] = useState(false);
    const [shareBusy, setShareBusy] = useState(false);
    // Bumped to load the same board afresh (after "Reload it").
    const [loadNonce, setLoadNonce] = useState(0);
    const creatingFirst = useRef(false);
    const [createFailed, setCreateFailed] = useState(false);

    const batchRow = useMemo(
        () =>
            (institute.data?.batches_for_sessions || []).find(
                (item) => item.id === packageSessionId
            ),
        [institute.data, packageSessionId]
    );
    const batchName = batchRow ? teachBatchLabel(batchRow as unknown as TeachBatch) : '';
    const batch = useMemo<BoardBatchRef | null>(() => {
        const row = batchRow as unknown as TeachBatch | undefined;
        if (!row?.package_dto?.id) return null;
        return {
            packageSessionId,
            courseId: row.package_dto.id,
            levelId: row.level?.id ?? '',
            sessionId: row.session?.id ?? '',
        };
    }, [batchRow, packageSessionId]);

    /**
     * The course a placed item lives in: the batch it was taken from when that
     * is another one this user can open, else the board's own batch.
     */
    const sourceBatchOf = (sourceId: string | undefined): BoardBatchRef | null => {
        if (!sourceId || sourceId === packageSessionId) return batch;
        const row = (institute.data?.batches_for_sessions || []).find(
            (item) => item.id === sourceId
        ) as unknown as TeachBatch | undefined;
        if (!row?.package_dto?.id) return null;
        return {
            packageSessionId: sourceId,
            courseId: row.package_dto.id,
            levelId: row.level?.id ?? '',
            sessionId: row.session?.id ?? '',
        };
    };

    /**
     * Whether this user can read the batch a placed item was taken from (another
     * teacher or an admin may have placed content from a batch that is not theirs).
     */
    const canReachSource = useCallback(
        (sourceId: string | undefined) =>
            sourceReachable({
                sourceId,
                batches: institute.data?.batches_for_sessions,
                scope,
                boardBatchId: packageSessionId,
            }),
        [institute.data, scope, packageSessionId]
    );

    const batchOf = (data: BoardEmbedData) => sourceBatchOf(data.package_session_id);

    const listKey = classBoardsQueryKey(instituteId, packageSessionId);
    const list = useQuery({
        queryKey: classBoardsQueryKey(instituteId, packageSessionId),
        queryFn: () => fetchClassBoards(instituteId, packageSessionId),
        enabled: !!instituteId && !!packageSessionId,
        staleTime: 0,
        retry: 1,
    });

    const createBoard = useCallback(
        async (name: string): Promise<ClassBoardItem> => {
            const created = await createClassBoard({
                institute_id: instituteId,
                package_session_id: packageSessionId,
                name,
            });
            await queryClient.invalidateQueries({ queryKey: listKey });
            return created;
        },
        // listKey is rebuilt every render from the two ids below.
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [instituteId, packageSessionId, queryClient]
    );

    // No board in the URL: open the latest, or make the first one.
    useEffect(() => {
        if (boardId || !list.isSuccess || !ready) return;
        const latest = list.data[0];
        if (latest) {
            onOpenBoard(latest.id, true);
            return;
        }
        if (creatingFirst.current) return;
        creatingFirst.current = true;
        setCreateFailed(false);
        createBoard(t('boards.firstName')).then(
            (created) => {
                creatingFirst.current = false;
                onOpenBoard(created.id, true);
            },
            () => {
                creatingFirst.current = false;
                setCreateFailed(true);
            }
        );
    }, [boardId, list.isSuccess, list.data, onOpenBoard, createBoard, t, ready]);

    const detail = useQuery({
        queryKey: [...classBoardQueryKey(boardId || ''), loadNonce],
        queryFn: () => fetchClassBoard(boardId || ''),
        enabled: !!boardId,
        // Always the server's copy: a board is edited from one place at a time.
        staleTime: 0,
        gcTime: 0,
        retry: 1,
        refetchOnWindowFocus: false,
        refetchOnReconnect: false,
    });

    const boards = list.data || [];
    const current = boards.find((item) => item.id === boardId);
    const shared = current?.shared_with_learners ?? detail.data?.shared_with_learners ?? false;

    const nextBoardName = () => t('boards.numbered', { number: boards.length + 1 });

    const onCreateBoard = () => {
        setBusy(true);
        createBoard(nextBoardName())
            .then(
                (created) => onOpenBoard(created.id, false),
                () => toast.error(t('boards.createFailed'))
            )
            .finally(() => setBusy(false));
    };

    const onRenameBoard = async (id: string, name: string) => {
        setBusy(true);
        try {
            await updateClassBoard(id, { name });
            await queryClient.invalidateQueries({ queryKey: listKey });
        } catch (error) {
            toast.error(t('boards.renameFailed'));
        } finally {
            setBusy(false);
        }
    };

    /** Resolves true once the board is gone on the server (whatever happens after that). */
    const onDeleteBoard = async (id: string): Promise<boolean> => {
        setBusy(true);
        let gone = false;
        try {
            await deleteClassBoard(id);
            gone = true;
            await queryClient.invalidateQueries({ queryKey: listKey });
            toast.success(t('boards.deleted'));
            if (id === boardId) {
                // The open board is gone: fall back to the latest (or a new first one).
                const rest = boards.filter((item) => item.id !== id);
                const next = rest[0];
                if (next) onOpenBoard(next.id, true);
                else {
                    const created = await createBoard(t('boards.firstName'));
                    onOpenBoard(created.id, true);
                }
            }
        } catch (error) {
            toast.error(t('boards.deleteFailed'));
        } finally {
            setBusy(false);
        }
        return gone;
    };

    const onShareChange = (next: boolean) => {
        if (!boardId) return;
        setShareBusy(true);
        updateClassBoard(boardId, { shared: next })
            .then(
                async () => {
                    await queryClient.invalidateQueries({ queryKey: listKey });
                    toast.success(next ? t('bar.shareOn') : t('bar.shareOff'));
                },
                () => toast.error(t('bar.shareFailed'))
            )
            .finally(() => setShareBusy(false));
    };

    /** "Keep mine as a copy": a new board with the local scene, then open it. */
    const onKeepCopy = async (sceneJson: string) => {
        const name = t('boards.copyName', { name: detail.data?.name ?? '' }).slice(0, 200);
        const created = await createBoard(name);
        const saved = await saveClassBoardScene(created.id, sceneJson, created.version);
        if (saved.kind !== 'saved') throw new Error('copy not saved');
        toast.success(t('conflict.copied', { name }));
        onOpenBoard(created.id, true);
    };

    /** "Teach this": find the lecture in the course, then open Teach on it for this batch. */
    const onTeachLecture = (data: BoardEmbedData) => {
        if (!batch || !boardId) return;
        // Teach keeps ink and progress for the board's batch, on its own course.
        if (data.package_session_id && data.package_session_id !== packageSessionId) {
            toast(t('strip.teachOtherCourse'));
            return;
        }
        lookUpLecturePlace(queryClient, batch, data.chapter_id).then(
            (place) => {
                if (!place) {
                    toast.error(t('strip.teachNotFound'));
                    return;
                }
                onOpenSlide(
                    {
                        courseId: batch.courseId,
                        levelId: batch.levelId,
                        sessionId: batch.sessionId,
                        subjectId: place.subjectId,
                        moduleId: place.moduleId,
                        chapterId: data.chapter_id || '',
                        slideId: data.slide_id,
                    },
                    { boardId }
                );
            },
            () => toast.error(t('strip.teachNotFound'))
        );
    };

    /** A card's "Open": the slide in its own viewer, in a new tab. */
    const openSlideInTab = (data: BoardEmbedData) => {
        const from = batchOf(data);
        if (!from) {
            toast.error(t('strip.openNotFound'));
            return;
        }
        lookUpLecturePlace(queryClient, from, data.chapter_id).then(
            (place) => {
                if (!place) {
                    toast.error(t('strip.openNotFound'));
                    return;
                }
                const opened = onOpenSlideInTab({
                    courseId: from.courseId,
                    levelId: from.levelId,
                    sessionId: from.sessionId,
                    subjectId: place.subjectId,
                    moduleId: place.moduleId,
                    chapterId: data.chapter_id || '',
                    slideId: data.slide_id,
                });
                if (!opened) toast.error(t('strip.openBlocked'));
            },
            () => toast.error(t('strip.openNotFound'))
        );
    };

    if (!instituteId || !packageSessionId) {
        return <Notice message={t('load.noBatch')} onBack={onBack} />;
    }
    if (list.isError || createFailed) {
        return (
            <Notice
                message={t('load.listFailed')}
                onBack={onBack}
                onRetry={() => {
                    setCreateFailed(false);
                    void list.refetch();
                }}
            />
        );
    }
    if (boardId && detail.isError) {
        return (
            <Notice
                message={t('load.boardFailed')}
                onBack={onBack}
                onRetry={() => void detail.refetch()}
                // The board in the URL may be gone: offer the latest one instead.
                onOther={
                    boards[0] && boards[0].id !== boardId
                        ? () => onOpenBoard(boards[0]?.id ?? '', true)
                        : undefined
                }
            />
        );
    }
    if (!boardId || !detail.data || detail.isFetching || institute.isLoading) {
        return (
            <div
                className="fixed inset-0 z-50 flex items-center justify-center gap-2 bg-white text-body text-neutral-500"
                role="status"
            >
                <Spinner size={22} className="animate-spin" />
                {t('load.loading')}
            </div>
        );
    }

    return (
        <BoardBatchContext.Provider value={packageSessionId}>
            <BoardWorkspace
                key={`${detail.data.id}:${loadNonce}`}
                board={detail.data}
                batch={batch}
                batchName={batchName}
                boards={boards}
                boardsBusy={busy}
                shared={shared}
                shareBusy={shareBusy}
                onBack={onBack}
                onOpenBoard={(id) => onOpenBoard(id, false)}
                onCreateBoard={onCreateBoard}
                onRenameBoard={onRenameBoard}
                onDeleteBoard={onDeleteBoard}
                onShareChange={onShareChange}
                onReload={() => setLoadNonce((n) => n + 1)}
                onKeepCopy={onKeepCopy}
                onTeachLecture={onTeachLecture}
                onOpenSlideInTab={openSlideInTab}
                sourceBatchOf={sourceBatchOf}
                canReachSource={canReachSource}
                onOpenLecture={(place) => {
                    if (!batch) return;
                    onOpenSlide(
                        {
                            courseId: batch.courseId,
                            levelId: batch.levelId,
                            sessionId: batch.sessionId,
                            ...place,
                        },
                        null
                    );
                }}
            />
        </BoardBatchContext.Provider>
    );
}

function Notice({
    message,
    onBack,
    onRetry,
    onOther,
}: {
    message: string;
    onBack: () => void;
    onRetry?: () => void;
    onOther?: () => void;
}) {
    const { t } = useTranslation('classBoard');
    return (
        <div className="fixed inset-0 z-50 flex flex-col items-center justify-center gap-4 bg-white p-6 text-center">
            <WarningCircle size={32} className="text-danger-500" />
            <p className="max-w-md text-body text-neutral-600">{message}</p>
            <div className="flex flex-wrap items-center justify-center gap-2">
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="large"
                    className="h-11 sm:min-w-0"
                    onClick={onBack}
                >
                    <ArrowLeft size={18} className="rtl:rotate-180" />
                    {t('bar.back')}
                </MyButton>
                {onOther && (
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="large"
                        className="h-11 sm:min-w-0"
                        onClick={onOther}
                    >
                        {t('load.openLatest')}
                    </MyButton>
                )}
                {onRetry && (
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="large"
                        className="h-11 sm:min-w-0"
                        onClick={onRetry}
                    >
                        {t('load.retry')}
                    </MyButton>
                )}
            </div>
        </div>
    );
}

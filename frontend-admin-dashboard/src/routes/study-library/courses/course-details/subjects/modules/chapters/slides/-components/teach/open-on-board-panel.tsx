import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Plus, Spinner, WarningCircle } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { formatDateTime } from '@/lib/formatters';
import { classBoardsQueryKey, createClassBoard, fetchClassBoards } from '@/services/class-board';
import type { BoardEmbedData } from '@/components/common/class-board/board-scene';

/**
 * Teach → class board. The teacher picks one of this batch's boards (or a new
 * one); the class is ended cleanly, the lecture is placed on that board at the
 * step / page Teach is on, and the board opens.
 *
 * Rendered inside the Teach container (not a portalled dialog) so it stays
 * visible while the container is in browser full screen.
 */
interface OpenOnBoardPanelProps {
    instituteId: string;
    packageSessionId: string;
    batchName: string;
    /** The lecture as it should land on the board (position = where Teach is now). */
    lecture: BoardEmbedData;
    /** Stamps the final position and saves ink + progress. Resolves false when something is unsaved. */
    endSitting: () => Promise<boolean>;
    onOpened: (boardId: string) => void;
    onCancel: () => void;
}

type Failure = 'unsaved' | 'too_big' | 'failed';

export function OpenOnBoardPanel({
    instituteId,
    packageSessionId,
    batchName,
    lecture,
    endSitting,
    onOpened,
    onCancel,
}: OpenOnBoardPanelProps) {
    const { t } = useTranslation('classBoard');
    const [busy, setBusy] = useState(false);
    const [failure, setFailure] = useState<Failure | null>(null);
    const boards = useQuery({
        queryKey: classBoardsQueryKey(instituteId, packageSessionId),
        queryFn: () => fetchClassBoards(instituteId, packageSessionId),
        staleTime: 0,
        retry: 1,
    });
    const list = boards.data || [];

    const open = async (existingId: string | null) => {
        if (busy) return;
        setBusy(true);
        setFailure(null);
        try {
            // 1. End the class cleanly before leaving Teach.
            const saved = await endSitting();
            if (!saved) {
                setFailure('unsaved');
                return;
            }
            // 2. The board: the chosen one, or a new one.
            const boardId =
                existingId ??
                (
                    await createClassBoard({
                        institute_id: instituteId,
                        package_session_id: packageSessionId,
                        name: t('boards.numbered', { number: list.length + 1 }),
                    })
                ).id;
            // 3. Place the lecture in the board's saved scene (the canvas code loads only now).
            const placer = await import('@/components/common/class-board/place-on-board');
            try {
                await placer.placeLectureOnBoard({
                    boardId,
                    data: lecture,
                    viewport: { width: window.innerWidth, height: window.innerHeight },
                });
            } catch (error) {
                if (error instanceof placer.BoardPlacementError && error.reason === 'too_big') {
                    setFailure('too_big');
                    return;
                }
                throw error;
            }
            onOpened(boardId);
        } catch (error) {
            setFailure('failed');
        } finally {
            setBusy(false);
        }
    };

    return (
        <div
            className="absolute inset-0 flex items-center justify-center bg-neutral-900/80 p-4"
            role="dialog"
            aria-modal="true"
            aria-labelledby="open-on-board-heading"
            data-testid="open-on-board"
        >
            <div className="flex max-h-full w-full max-w-md flex-col gap-4 overflow-hidden rounded-lg bg-white p-6 text-neutral-600 shadow-lg">
                <div className="flex flex-col gap-1">
                    <h2
                        id="open-on-board-heading"
                        className="text-h3 font-semibold text-neutral-700"
                    >
                        {t('teach.heading')}
                    </h2>
                    <p className="text-caption text-neutral-500">
                        {t('teach.help', { batch: batchName })}
                    </p>
                </div>

                {boards.isLoading && (
                    <div className="flex items-center gap-2 text-body" role="status">
                        <Spinner size={20} className="animate-spin" />
                        {t('load.loading')}
                    </div>
                )}
                {boards.isError && (
                    <div className="flex items-center gap-2 text-body text-danger-600">
                        <WarningCircle size={20} />
                        <span className="flex-1">{t('load.listFailed')}</span>
                        <MyButton
                            type="button"
                            buttonType="text"
                            scale="small"
                            onClick={() => void boards.refetch()}
                        >
                            {t('load.retry')}
                        </MyButton>
                    </div>
                )}

                {boards.isSuccess && (
                    <ul className="flex min-h-0 flex-col gap-2 overflow-y-auto">
                        <li>
                            <MyButton
                                type="button"
                                buttonType="primary"
                                scale="large"
                                className="h-12 w-full justify-start gap-2 px-3 sm:min-w-0"
                                disable={busy}
                                onClick={() => void open(null)}
                                data-testid="open-on-board-new"
                            >
                                <Plus size={18} />
                                {t('boards.new')}
                            </MyButton>
                        </li>
                        {list.map((board) => (
                            <li key={board.id}>
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="large"
                                    className="h-auto min-h-12 w-full flex-col items-start justify-center gap-0 whitespace-normal px-3 py-2 text-start sm:min-w-0"
                                    disable={busy}
                                    onClick={() => void open(board.id)}
                                    data-testid={`open-on-board-${board.id}`}
                                >
                                    <span className="w-full break-words text-body font-semibold text-neutral-700">
                                        {board.name}
                                    </span>
                                    {board.updated_at && (
                                        <span className="w-full text-caption text-neutral-500">
                                            {t('boards.updated', {
                                                date: formatDateTime(board.updated_at),
                                            })}
                                        </span>
                                    )}
                                </MyButton>
                            </li>
                        ))}
                    </ul>
                )}

                {busy && (
                    <div className="flex items-center gap-2 text-caption" role="status">
                        <Spinner size={16} className="animate-spin" />
                        {t('teach.working')}
                    </div>
                )}
                {failure && (
                    <p className="text-caption text-danger-600" role="alert">
                        {t(`teach.${failure}`)}
                    </p>
                )}

                <div className="flex justify-end">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        disable={busy}
                        onClick={onCancel}
                    >
                        {t('teach.keepTeaching')}
                    </MyButton>
                </div>
            </div>
        </div>
    );
}

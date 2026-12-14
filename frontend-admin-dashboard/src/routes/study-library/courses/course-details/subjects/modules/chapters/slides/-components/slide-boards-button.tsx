import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { CaretRight, ChalkboardSimple } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { formatDateTime } from '@/lib/formatters';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { fetchSlideBoards, slideBoardsQueryKey } from '@/services/class-board';
import { CLASS_BOARD_ROUTE } from './teach/teach-return';

/**
 * "2 class boards" in the slide's toolbar: the class boards this slide has been
 * placed on, most recently used first. Admins see every board; teachers see
 * the boards of the batches they teach (and ones they made). Renders nothing
 * until there is at least one, so a slide never on a board looks as before.
 */
export function SlideBoardsButton({ slideId }: { slideId: string }) {
    const { t } = useTranslation('classBoard');
    const navigate = useNavigate();
    const [open, setOpen] = useState(false);
    const instituteId = getCurrentInstituteId() || '';
    const boards = useQuery({
        queryKey: slideBoardsQueryKey(instituteId, slideId),
        queryFn: () => fetchSlideBoards(instituteId, slideId),
        enabled: !!instituteId && !!slideId,
        retry: false,
        refetchOnWindowFocus: false,
        staleTime: 60 * 1000,
    });
    const list = boards.data || [];
    if (!list.length) return null;

    const openBoard = (boardId: string, packageSessionId: string) => {
        setOpen(false);
        void navigate({ to: CLASS_BOARD_ROUTE, search: { packageSessionId, boardId } });
    };

    return (
        <Popover open={open} onOpenChange={setOpen}>
            <PopoverTrigger asChild>
                <MyButton
                    buttonType="secondary"
                    scale="medium"
                    layoutVariant="default"
                    title={t('slideBoards.title')}
                >
                    <ChalkboardSimple size={18} />
                    <span className="hidden md:inline">
                        {t('slideBoards.button', { count: list.length })}
                    </span>
                    <span className="md:hidden">{list.length}</span>
                </MyButton>
            </PopoverTrigger>
            <PopoverContent align="end" className="w-80 max-w-full p-2">
                <p className="px-2 py-1 text-caption font-semibold text-neutral-500">
                    {t('slideBoards.title')}
                </p>
                <ul className="max-h-80 divide-y divide-neutral-200 overflow-y-auto">
                    {list.map((board) => {
                        const batchId = board.package_session_id || '';
                        const used = board.updated_at ? formatDateTime(board.updated_at) : '';
                        return (
                            <li key={board.id}>
                                <MyButton
                                    buttonType="text"
                                    scale="medium"
                                    disable={!batchId}
                                    onClick={() => openBoard(board.id, batchId)}
                                    className="h-auto min-h-12 w-full min-w-0 justify-between gap-3 rounded-lg px-2 py-2 text-start hover:bg-neutral-100"
                                >
                                    <span className="min-w-0 flex-1">
                                        <span className="block truncate text-body font-medium text-neutral-700">
                                            {board.name}
                                        </span>
                                        {(board.batch_name || used) && (
                                            <span className="block truncate text-caption font-normal text-neutral-500">
                                                {[
                                                    board.batch_name,
                                                    used && t('slideBoards.lastUsed', { date: used }),
                                                ]
                                                    .filter(Boolean)
                                                    .join(' · ')}
                                            </span>
                                        )}
                                    </span>
                                    <CaretRight
                                        size={18}
                                        className="shrink-0 text-neutral-400 rtl:rotate-180"
                                    />
                                </MyButton>
                            </li>
                        );
                    })}
                </ul>
            </PopoverContent>
        </Popover>
    );
}

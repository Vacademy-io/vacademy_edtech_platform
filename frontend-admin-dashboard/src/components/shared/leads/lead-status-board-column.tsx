import { useTranslation } from 'react-i18next';
import { useEffect, useMemo, useRef } from 'react';
import { useInfiniteQuery } from '@tanstack/react-query';
import { useDraggable, useDroppable } from '@dnd-kit/core';
import { ArrowsDownUp, CircleNotch } from '@phosphor-icons/react';
import { Skeleton } from '@/components/ui/skeleton';
import { formatNumber } from '@/lib/formatters';
import { cn } from '@/lib/utils';
import { useLeadProfiles } from '@/hooks/use-lead-profiles';
import { NO_STATUS_KEY, type LeadStatus } from '@/hooks/use-lead-statuses';
import { MyDropdown } from '@/components/design-system/dropdown';
import type { LeadCardVM } from './lead-view-model';
import type { LeadActionHandlers } from './lead-actions';
import { LeadCard } from './lead-card';

/**
 * LeadStatusBoardColumn — one status column of the drag-and-drop lead board.
 * Owns its own infinite fetch (the surface's list fetcher narrowed to this
 * status via `lead_status_id`) and acts as a dnd-kit drop target keyed by the
 * status_key. Scrolling near the bottom auto-loads the next page.
 */

const BOARD_PAGE_SIZE = 20;

/** Per-column sort choice; maps to the backend sort params below. */
export type BoardColumnSort = 'RECENT' | 'NAME';

export const BOARD_SORT_PARAMS: Record<
    BoardColumnSort,
    { sort_by: string; sort_direction: 'ASC' | 'DESC' }
> = {
    RECENT: { sort_by: 'SUBMITTED_AT', sort_direction: 'DESC' },
    // PARENT_NAME = the name submitted on the lead form (see AudienceResponseRepository).
    NAME: { sort_by: 'PARENT_NAME', sort_direction: 'ASC' },
};

const SORT_WORDS: Record<BoardColumnSort, string> = {
    RECENT: 'leadBoard.sortRecent',
    NAME: 'leadBoard.sortName',
};

/** The strip above the board jumps to a column by this id. */
export const boardColumnId = (statusKey: string) => `lead-board-column-${statusKey}`;

interface BoardPage {
    content: unknown[];
    last: boolean;
    totalElements: number;
}

interface LeadStatusBoardColumnProps {
    status: LeadStatus;
    fetchFn: (payload: Record<string, unknown>) => Promise<BoardPage>;
    /** Scope + shared filters; NOT status/sort/page/size (the column owns those). */
    basePayload: Record<string, unknown>;
    surfaceId: string;
    scopeId: string;
    sort: BoardColumnSort;
    onSortChange: (sort: BoardColumnSort) => void;
    showScore: boolean;
    showOps: boolean;
    /** Raw API lead → view-model adapter (recentLeadToVM for the leads surfaces). */
    toVM: (raw: unknown) => LeadCardVM;
    actions: LeadActionHandlers;
    /** Cards optimistically moved INTO this column (rendered on top until the refetch lands). */
    pendingIn: LeadCardVM[];
    /** Keys of cards optimistically moved OUT of this column (hidden until the refetch lands). */
    pendingOutKeys: Set<string>;
    /** Key of the card currently being dragged (dimmed in place). */
    activeDragKey: string | null;
    /** Optional extra chip per card (the board's sub-status chip on a stage column). */
    cardBadge?: (vm: LeadCardVM) => React.ReactNode;
}

/** Draggable wrapper — the whole card is the drag handle; a plain click still
 *  opens the side view because the DndContext's PointerSensor requires ~8px of
 *  movement before a drag activates. Cards without a responseId can't have
 *  their status changed, so they aren't draggable. */
function DraggableLeadCard({
    vm,
    columnKey,
    dimmed,
    children,
}: {
    vm: LeadCardVM;
    columnKey: string;
    dimmed: boolean;
    children: React.ReactNode;
}) {
    const { attributes, listeners, setNodeRef, isDragging } = useDraggable({
        id: vm.key,
        data: { vm, fromKey: columnKey },
        disabled: !vm.responseId,
    });
    return (
        <div
            ref={setNodeRef}
            {...listeners}
            {...attributes}
            className={cn(
                vm.responseId && 'cursor-grab active:cursor-grabbing',
                (isDragging || dimmed) && 'opacity-40'
            )}
        >
            {children}
        </div>
    );
}

export function LeadStatusBoardColumn({
    status,
    fetchFn,
    basePayload,
    surfaceId,
    scopeId,
    sort,
    onSortChange,
    showScore,
    showOps,
    toVM,
    actions,
    pendingIn,
    pendingOutKeys,
    activeDragKey,
    cardBadge,
}: LeadStatusBoardColumnProps) {
    const { t: tPages } = useTranslation('crmPages');
    const baseKey = JSON.stringify(basePayload);
    const sortParams = BOARD_SORT_PARAMS[sort];

    const { data, isLoading, isError, fetchNextPage, hasNextPage, isFetchingNextPage } =
        useInfiniteQuery({
            // baseKey serializes basePayload; status_key + sort identify the
            // column's own params, so the key fully captures the request.
            // eslint-disable-next-line @tanstack/query/exhaustive-deps
            queryKey: ['lead-board', surfaceId, scopeId, baseKey, status.status_key, sort],
            queryFn: ({ pageParam }) =>
                fetchFn({
                    ...basePayload,
                    lead_status_id: status.status_key,
                    ...sortParams,
                    page: pageParam,
                    size: BOARD_PAGE_SIZE,
                }),
            initialPageParam: 0,
            getNextPageParam: (lastPage, allPages) => (lastPage.last ? undefined : allPages.length),
            enabled: !!scopeId,
            staleTime: 30 * 1000,
        });

    const pendingInKeys = useMemo(() => new Set(pendingIn.map((v) => v.key)), [pendingIn]);
    const vms = useMemo(() => {
        const fetched = (data?.pages ?? []).flatMap((p) => p.content).map((raw) => toVM(raw));
        // Hide cards dragged away; dedupe cards dragged in (the refetch may have
        // already landed while the optimistic entry is still present).
        const kept = fetched.filter((v) => !pendingOutKeys.has(v.key) && !pendingInKeys.has(v.key));
        return [...pendingIn, ...kept];
    }, [data, toVM, pendingIn, pendingInKeys, pendingOutKeys]);

    const userIds = useMemo(
        () => vms.map((v) => v.userId).filter((id): id is string => !!id),
        [vms]
    );
    const { profiles } = useLeadProfiles(userIds, showOps || showScore);

    const totalElements = data?.pages[0]?.totalElements;
    const headerCount =
        totalElements != null
            ? Math.max(0, totalElements - pendingOutKeys.size + pendingIn.length)
            : vms.length;

    // Drop target — the droppable id is the status_key the board resolves on drop.
    // The synthetic "No status" column only collects never-staged leads; a lead
    // can leave it but never be dropped back in (there is no status to assign).
    const { setNodeRef: setDropRef, isOver } = useDroppable({
        id: status.status_key,
        disabled: status.status_key === NO_STATUS_KEY,
    });

    // Infinite scroll: a sentinel near the bottom of the column's own scroll
    // area requests the next page as it comes into view.
    const scrollRef = useRef<HTMLDivElement | null>(null);
    const sentinelRef = useRef<HTMLDivElement | null>(null);
    useEffect(() => {
        const el = sentinelRef.current;
        if (!el || !hasNextPage) return;
        const observer = new IntersectionObserver(
            (entries) => {
                if (entries.some((e) => e.isIntersecting) && !isFetchingNextPage) {
                    void fetchNextPage();
                }
            },
            { root: scrollRef.current, rootMargin: '200px' }
        );
        observer.observe(el);
        return () => observer.disconnect();
    }, [hasNextPage, isFetchingNextPage, fetchNextPage]);

    return (
        <div
            ref={setDropRef}
            id={boardColumnId(status.status_key)}
            className={cn(
                'flex h-full w-72 shrink-0 scroll-ms-1 flex-col rounded-xl border transition-colors',
                isOver ? 'border-primary-300 bg-primary-50' : 'border-transparent bg-neutral-100/70'
            )}
        >
            <header className="flex shrink-0 items-center justify-between px-3 py-2.5">
                <div className="flex min-w-0 items-center gap-2">
                    <span
                        className={cn(
                            'size-2 shrink-0 rounded-full',
                            // The synthetic "No status" column has no catalog colour.
                            !status.color && 'bg-neutral-400'
                        )}
                        // Status colour is arbitrary user-picked hex — no token equivalent.
                        style={status.color ? { backgroundColor: status.color } : undefined}
                    />
                    <h2 className="truncate text-body font-semibold text-neutral-900">
                        {status.label}
                    </h2>
                    <span className="shrink-0 text-body tabular-nums text-neutral-600">
                        {formatNumber(headerCount)}
                    </span>
                </div>
                <MyDropdown
                    dropdownList={(Object.keys(SORT_WORDS) as BoardColumnSort[]).map((key) => ({
                        label: tPages(SORT_WORDS[key]),
                        value: key,
                    }))}
                    onSelect={(value) => onSortChange(value as BoardColumnSort)}
                    label={tPages('leadBoard.sortedBy', { name: tPages(SORT_WORDS[sort]) })}
                >
                    <span
                        className={cn(
                            'flex size-7 shrink-0 items-center justify-center rounded-md hover:bg-card hover:text-neutral-900',
                            sort === 'RECENT' ? 'text-neutral-600' : 'text-primary-500'
                        )}
                        title={tPages('leadBoard.sortedBy', { name: tPages(SORT_WORDS[sort]) })}
                    >
                        <ArrowsDownUp className="size-4" />
                    </span>
                </MyDropdown>
            </header>

            <div ref={scrollRef} className="min-h-0 flex-1 space-y-2 overflow-y-auto px-2 pb-2">
                {isLoading ? (
                    Array.from({ length: 3 }).map((_, i) => (
                        <Skeleton key={i} className="h-32 w-full rounded-lg" />
                    ))
                ) : isError ? (
                    <p className="px-1 py-6 text-center text-body text-danger-600">
                        {tPages('leadBoard.loadFailed')}
                    </p>
                ) : vms.length === 0 ? (
                    <p className="px-1 py-6 text-center text-body text-neutral-600">
                        {tPages('leadBoard.emptyColumn')}
                    </p>
                ) : (
                    vms.map((vm) => (
                        <DraggableLeadCard
                            key={vm.key}
                            vm={vm}
                            columnKey={status.status_key}
                            dimmed={activeDragKey === vm.key}
                        >
                            <LeadCard
                                vm={vm}
                                profile={vm.userId ? profiles[vm.userId] : undefined}
                                showScore={showScore}
                                showOps={showOps}
                                actions={actions}
                                badge={cardBadge?.(vm)}
                            />
                        </DraggableLeadCard>
                    ))
                )}

                {hasNextPage && (
                    <div
                        ref={sentinelRef}
                        className="flex items-center justify-center gap-1.5 py-2"
                    >
                        {totalElements != null && (
                            <span className="text-caption text-neutral-600">
                                {tPages('leadBoard.scrollMore', {
                                    left: Math.max(0, totalElements - vms.length),
                                })}
                            </span>
                        )}
                        <CircleNotch
                            className={cn(
                                'size-4 text-neutral-400',
                                isFetchingNextPage && 'animate-spin'
                            )}
                        />
                    </div>
                )}
            </div>
        </div>
    );
}

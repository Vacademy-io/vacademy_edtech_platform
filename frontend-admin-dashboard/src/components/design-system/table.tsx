// Safari compatibility: Using native HTML elements instead of wrapped components
// import {
//     Table,
//     TableBody,
//     TableCell,
//     TableHead,
//     TableHeader,
//     TableRow,
// } from '@/components/ui/table';
import { Skeleton } from '@/components/ui/skeleton';
import {
    flexRender,
    getCoreRowModel,
    useReactTable,
    RowSelectionState,
    OnChangeFn,
    ColumnDef,
    VisibilityState,
    ColumnResizeMode,
    ColumnSizingState,
    ColumnPinningState,
} from '@tanstack/react-table';
import { ChangeBatchDialog } from './table-components/student-menu-options/change-batch-dialog';
import { ExtendSessionDialog } from './table-components/student-menu-options/extend-session-dialog';
import { BulkExtendAccessDialog } from '@/routes/manage-students/students-list/-components/students-list/bulk-extend-access-dialog';
import { ReRegisterDialog } from './table-components/student-menu-options/re-register-dialog';
import { TerminateRegistrationDialog } from './table-components/student-menu-options/terminate-registration-dialog';
import { useDialogStore } from '../../routes/manage-students/students-list/-hooks/useDialogStore';
import { DeleteStudentDialog } from './table-components/student-menu-options/delete-student-dialog';
import { ColumnWidthConfig } from './utils/constants/table-layout';
import { DashboardLoader } from '../core/dashboard-loader';
import { useJoined } from './joined-context';
import React, { useState, useCallback } from 'react';
import { useTranslation } from 'react-i18next';
import {
    DndContext,
    closestCenter,
    PointerSensor,
    useSensor,
    useSensors,
    type DragEndEvent,
} from '@dnd-kit/core';
import {
    SortableContext,
    arrayMove,
    horizontalListSortingStrategy,
    useSortable,
} from '@dnd-kit/sortable';
import { CSS } from '@dnd-kit/utilities';
import { DotsSixVertical } from '@phosphor-icons/react';
import { useCompactMode } from '@/hooks/use-compact-mode';
import { cn } from '@/lib/utils';

// One table look for the whole app: a quiet header, hairlines between rows, no vertical
// rules. Header and cells share the same side padding so their text lines up.
const headerCellCss = (isCompact: boolean) =>
    cn(
        'overflow-visible bg-neutral-50 text-start align-middle font-medium text-neutral-600',
        isCompact ? 'h-8 px-2 text-xs' : 'h-10 px-3 text-caption'
    );
const bodyCellCss = (isCompact: boolean) =>
    cn(
        'bg-white align-middle font-regular text-neutral-800 transition-colors group-hover/row:bg-neutral-50 group-data-[state=selected]/row:bg-primary-50',
        isCompact ? 'px-2 py-1 text-xs' : 'px-3 py-2.5 text-body'
    );

// Resize handle component
const ResizeHandle = ({ header, table }: { header: any; table: any }) => {
    const [isHovered, setIsHovered] = useState(false);

    // Safety checks
    if (!header || !table) {
        return null;
    }

    // Get resize state safely
    const isResizing = header?.column?.getIsResizing?.() || false;
    const deltaOffset = table?.getState?.()?.columnSizingInfo?.deltaOffset || 0;
    const resizeHandler = header?.getResizeHandler?.();

    // Don't render if resize handler is not available or column can't be resized
    if (!resizeHandler || !header?.column?.getCanResize?.()) {
        return null;
    }

    return (
        <div
            onMouseDown={resizeHandler}
            onTouchStart={resizeHandler}
            onMouseEnter={() => setIsHovered(true)}
            onMouseLeave={() => setIsHovered(false)}
            className={`
                absolute end-0 top-0 z-10 flex h-full w-2
                cursor-col-resize touch-none select-none items-center justify-center
            `}
            style={{
                transform: isResizing ? `translateX(${deltaOffset}px)` : '',
            }}
        >
            {/* Visual indicator */}
            <div
                className={`
                    h-4 w-0.5 rounded-full transition-opacity
                    ${isHovered || isResizing
                        ? 'bg-primary-500'
                        : 'bg-neutral-300 opacity-0 group-hover/head:opacity-100'
                    }
                `}
            />

            {/* Invisible wider hit area for easier dragging */}
            <div className="absolute inset-0 -left-2 w-4" />
        </div>
    );
};

/**
 * A header cell that can be dragged to a new column position. Only rendered when the caller
 * opts into `enableColumnReorder`, so tables that don't want it are untouched.
 *
 * The grip is a dedicated handle rather than the whole cell: the cell already owns a resize
 * handle on its right edge and (on some tables) a sort-on-click, and a whole-cell drag would
 * swallow both.
 */
const SortableHeaderCell = ({
    header,
    table,
    isCompact,
    columnWidths,
    minColumnWidth,
    maxColumnWidth,
    onHeaderClick,
}: {
    header: any;
    table: any;
    isCompact: boolean;
    columnWidths?: ColumnWidthConfig;
    minColumnWidth: number;
    maxColumnWidth: number;
    onHeaderClick?: () => void;
}) => {
    const { attributes, listeners, setNodeRef, transform, transition, isDragging } = useSortable({
        id: header.column.id,
    });

    const headerDef = header.column.columnDef.header;
    const label = typeof headerDef === 'string' ? headerDef : header.column.id;

    return (
        <th
            ref={setNodeRef}
            className={cn(
                'group relative',
                headerCellCss(isCompact),
                columnWidths?.[header.column.id] || ''
            )}
            style={{
                width: header?.getSize?.(),
                minWidth: header?.column?.columnDef?.minSize || minColumnWidth,
                maxWidth: header?.column?.columnDef?.maxSize || maxColumnWidth,
                position: 'relative',
                // Falls back to the Safari compositing hint the static header uses.
                transform: transform ? CSS.Translate.toString(transform) : 'translate3d(0, 0, 0)',
                transition,
                opacity: isDragging ? 0.7 : 1,
                zIndex: isDragging ? 40 : undefined,
                backfaceVisibility: 'hidden',
                WebkitBackfaceVisibility: 'hidden',
            }}
            onClick={(e) => {
                if (header?.column?.getIsResizing?.()) {
                    e.preventDefault();
                    return;
                }
                if (onHeaderClick) onHeaderClick();
            }}
        >
            <div className="flex h-full items-center justify-between gap-1">
                <button
                    type="button"
                    className="cursor-grab touch-none text-neutral-400 opacity-0 transition-opacity hover:text-neutral-600 focus:opacity-100 active:cursor-grabbing group-hover:opacity-100"
                    aria-label={`Reorder ${label} column`}
                    onClick={(e) => e.stopPropagation()}
                    {...attributes}
                    {...listeners}
                >
                    <DotsSixVertical size={14} weight="bold" />
                </button>
                <div className="min-w-0 flex-1">
                    {header.isPlaceholder ? null : flexRender(headerDef, header.getContext())}
                </div>
                {header?.column?.getCanResize?.() && <ResizeHandle header={header} table={table} />}
            </div>
        </th>
    );
};

/** The non-draggable regular header cell — the layout every table had before reordering. */
const StaticHeaderCell = ({
    header,
    table,
    isCompact,
    columnWidths,
    minColumnWidth,
    maxColumnWidth,
    onHeaderClick,
}: {
    header: any;
    table: any;
    isCompact: boolean;
    columnWidths?: ColumnWidthConfig;
    minColumnWidth: number;
    maxColumnWidth: number;
    onHeaderClick?: () => void;
}) => (
    <th
        className={cn(
            'relative',
            headerCellCss(isCompact),
            columnWidths?.[header.column.id] || ''
        )}
        style={{
            width: header?.getSize?.(),
            minWidth: header?.column?.columnDef?.minSize || minColumnWidth,
            maxWidth: header?.column?.columnDef?.maxSize || maxColumnWidth,
            position: 'relative',
            transform: 'translate3d(0, 0, 0)',
            WebkitTransform: 'translate3d(0, 0, 0)',
            backfaceVisibility: 'hidden',
            WebkitBackfaceVisibility: 'hidden',
        }}
        onClick={(e) => {
            // Prevent click when resizing
            if (header?.column?.getIsResizing?.()) {
                e.preventDefault();
                return;
            }
            if (onHeaderClick) onHeaderClick();
        }}
    >
        <div className="flex h-full items-center justify-between">
            <div className="flex-1">
                {header.isPlaceholder
                    ? null
                    : flexRender(header.column.columnDef.header, header.getContext())}
            </div>
            {header?.column?.getCanResize?.() && <ResizeHandle header={header} table={table} />}
        </div>
    </th>
);

export interface TableData<T> {
    content: T[];
    total_pages: number;
    page_no: number;
    page_size: number;
    total_elements: number;
    last: boolean;
}

interface MyTableProps<T> {
    data: TableData<T> | undefined;
    columns: ColumnDef<T>[];
    isLoading: boolean;
    error: unknown;
    onSort?: (columnId: string, direction: string) => void;
    rowSelection?: RowSelectionState;
    onRowSelectionChange?: OnChangeFn<RowSelectionState>;
    currentPage: number;
    columnWidths?: ColumnWidthConfig;
    scrollable?: boolean;
    className?: string;
    tableState?: { columnVisibility: VisibilityState };
    onCellClick?: (row: T, column: ColumnDef<T>) => void;
    onHeaderClick?: () => void;
    renderExpandedRow?: (row: T) => React.ReactNode | null;
    enableColumnResizing?: boolean;
    columnResizeMode?: ColumnResizeMode;
    onColumnSizingChange?: (sizing: any) => void;
    minColumnWidth?: number;
    maxColumnWidth?: number;
    enableColumnPinning?: boolean;
    /**
     * Opt in to dragging the (unpinned) column headers into a new order. Off by default so
     * every existing table renders exactly as before.
     *
     * The order is NOT held here — dropping calls `onColumnOrderChange` with the full new id
     * order and the parent is expected to reorder the `columns` prop it passes back in. That
     * keeps a single source of truth (the caller's persisted preference) instead of a copy
     * inside the table that would drift from it.
     */
    enableColumnReorder?: boolean;
    onColumnOrderChange?: (orderedColumnIds: string[]) => void;
    /**
     * Stretch the table to the width of its container (default). Column sizes (150px each
     * unless a column sets `size`) are minimums and the spare width is shared out; a
     * container narrower than their sum still scrolls sideways. Pass false for a table
     * that must stay exactly as wide as its columns.
     */
    fillContainer?: boolean;
}

export function MyTable<T>({
    data,
    columns,
    isLoading,
    error,
    onSort,
    columnWidths,
    rowSelection,
    onRowSelectionChange,
    scrollable = false,
    className = '',
    tableState,
    onCellClick,
    onHeaderClick,
    renderExpandedRow,
    enableColumnResizing = true,
    columnResizeMode = 'onChange',
    onColumnSizingChange,
    minColumnWidth = 50,
    maxColumnWidth = 1000,
    enableColumnPinning = true,
    enableColumnReorder = false,
    onColumnOrderChange,
    fillContainer = true,
}: MyTableProps<T>) {
    const { t } = useTranslation('designSystem');
    const { isCompact } = useCompactMode();
    // In an edge-to-edge card the card is the frame, and the first column starts under its title.
    const joined = useJoined();
    const frame = cn(
        'relative w-full overflow-hidden bg-white',
        joined
            ? '[&_td:first-child]:ps-4 [&_td:last-child]:pe-4 [&_th:first-child]:ps-4 [&_th:last-child]:pe-4 md:[&_td:first-child]:ps-5 md:[&_td:last-child]:pe-5 md:[&_th:first-child]:ps-5 md:[&_th:last-child]:pe-5'
            : 'rounded-xl border border-neutral-200'
    );

    // State for column resizing
    const [columnSizing, setColumnSizing] = useState<ColumnSizingState>({});

    // State for column pinning - determine which columns to pin based on available columns
    const getDefaultPinnedColumns = () => {
        if (!enableColumnPinning) return [];

        const columnIds = columns.map((col) => col.id || (col as any).accessorKey);
        const commonPinnedColumns = ['checkbox', 'details', 'full_name'];

        // Only pin columns that actually exist in the table
        const availablePinnedColumns = commonPinnedColumns.filter((colId) =>
            columnIds.includes(colId)
        );

        return availablePinnedColumns;
    };

    const [columnPinning, setColumnPinning] = useState<ColumnPinningState>({
        left: getDefaultPinnedColumns(),
    });

    // Handle column sizing changes
    const handleColumnSizingChange = useCallback(
        (updaterOrValue: any) => {
            const newSizing =
                typeof updaterOrValue === 'function'
                    ? updaterOrValue(columnSizing)
                    : updaterOrValue;

            setColumnSizing(newSizing);
            onColumnSizingChange?.(newSizing);
        },
        [columnSizing, onColumnSizingChange]
    );

    /** The headers rendered in the normal (unpinned) flow. */
    const regularHeaders = (headerGroup: any): any[] =>
        headerGroup.headers.filter((header: any) => !header.column.getIsPinned());

    // Column reordering (opt-in). Pinned columns are position-locked by definition, so only
    // the rest take part in the drag.
    const allColumnIds = React.useMemo(
        () =>
            columns
                .map((col) => col.id || (col as any).accessorKey)
                .filter((id): id is string => typeof id === 'string' && id.length > 0),
        [columns]
    );
    const reorderableColumnIds = React.useMemo(
        () => allColumnIds.filter((id) => !(columnPinning.left || []).includes(id)),
        [allColumnIds, columnPinning]
    );
    // 8px of travel before a drag starts, so clicking a header still behaves like a click.
    const reorderSensors = useSensors(
        useSensor(PointerSensor, { activationConstraint: { distance: 8 } })
    );
    const handleHeaderDragEnd = useCallback(
        (event: DragEndEvent) => {
            const { active, over } = event;
            if (!over || active.id === over.id) return;
            const from = allColumnIds.indexOf(String(active.id));
            const to = allColumnIds.indexOf(String(over.id));
            if (from < 0 || to < 0) return;
            onColumnOrderChange?.(arrayMove(allColumnIds, from, to));
        },
        [allColumnIds, onColumnOrderChange]
    );

    const table = useReactTable({
        data: data?.content || [],
        columns,
        getCoreRowModel: getCoreRowModel(),
        meta: { onSort },
        state: {
            columnVisibility: tableState?.columnVisibility || {},
            rowSelection,
            columnSizing,
            columnPinning,
        },
        enableRowSelection: true,
        enableColumnResizing,
        enableColumnPinning,
        columnResizeMode,
        onColumnSizingChange: handleColumnSizingChange,
        defaultColumn: {
            minSize: minColumnWidth,
            maxSize: maxColumnWidth,
        },
        debugTable: false,
        debugHeaders: false,
        debugColumns: false,
        onRowSelectionChange: (updaterOrValue) => {
            if (typeof updaterOrValue === 'function') {
                if (rowSelection) {
                    const newSelection = updaterOrValue(rowSelection);
                    if (onRowSelectionChange) {
                        onRowSelectionChange(newSelection);
                    }
                }
            } else {
                if (onRowSelectionChange) {
                    onRowSelectionChange(updaterOrValue);
                }
            }
        },
        autoResetPageIndex: false,
    });

    const {
        isChangeBatchOpen,
        isExtendSessionOpen,
        isBulkExtendAccessOpen,
        isReRegisterOpen,
        isTerminateRegistrationOpen,
        isDeleteOpen,
        closeAllDialogs,
    } = useDialogStore();

    if (isLoading) {
        return (
            <div className={`h-auto w-full ${className}`}>
                <div className={frame}>
                    <div className="overflow-hidden">
                        <table className="w-full caption-bottom text-sm border-collapse" style={{ tableLayout: 'fixed' }} aria-busy="true">
                            <thead className="sticky top-0 z-30 border-b">
                                <tr>
                                    {columns.map((col, i) => (
                                        <th key={i} className={headerCellCss(isCompact)}>
                                            {typeof col.header === 'string' ? col.header : <Skeleton className="h-3 w-16 bg-neutral-200" />}
                                        </th>
                                    ))}
                                </tr>
                            </thead>
                            <tbody>
                                {Array.from({ length: 10 }).map((_, i) => (
                                    <tr key={i} className="border-b last:border-0">
                                        {columns.map((_, colIndex) => (
                                            <td key={colIndex} className={bodyCellCss(isCompact)}>
                                                <Skeleton className={cn('my-0.5 h-4', colIndex % 3 === 0 ? 'w-4/5' : 'w-3/5')} />
                                            </td>
                                        ))}
                                    </tr>
                                ))}
                            </tbody>
                        </table>
                    </div>
                </div>
            </div>
        );
    }
    if (error) {
        return (
            <div
                role="alert"
                className={cn(frame, 'px-6 py-10 text-center', className)}
            >
                <p className="text-body font-semibold text-neutral-900">{t('table.errorTitle')}</p>
                <p className="mt-1 text-body text-neutral-600">{t('table.errorBody')}</p>
            </div>
        );
    }
    if (!data) return null;
    if (!table) return <DashboardLoader />;

    const tableTree = (
        <div className={`h-auto w-full ${className}`}>
            {/* Resizing indicator */}
            {table?.getState?.()?.columnSizingInfo?.isResizingColumn && (
                <div className="absolute start-0 top-0 z-20 h-0.5 w-full bg-primary-100">
                    <div className="h-full bg-primary-500 transition-all duration-150 ease-out" />
                </div>
            )}

            <div className={frame}>
                <div
                    className="max-h-table-scroll overflow-auto"
                    style={{
                        WebkitOverflowScrolling: 'touch',
                        transform: 'translate3d(0, 0, 0)',
                        WebkitTransform: 'translate3d(0, 0, 0)',
                        willChange: 'scroll-position',
                        isolation: 'isolate',
                    }}
                >
                    <table
                        className="w-full caption-bottom text-sm"
                        style={{
                            width: fillContainer
                                ? '100%'
                                : table?.getCenterTotalSize?.() || 'auto',
                            minWidth: table?.getCenterTotalSize?.() || '100%',
                            transform: 'translate3d(0, 0, 0)',
                            WebkitTransform: 'translate3d(0, 0, 0)',
                            borderCollapse: 'collapse',
                            tableLayout: 'fixed',
                        }}
                    >
                        <thead
                            className="sticky top-0 z-30 border-b bg-neutral-50"
                            style={{
                                transform: 'translate3d(0, 0, 0)',
                                WebkitTransform: 'translate3d(0, 0, 0)',
                                backfaceVisibility: 'hidden',
                                WebkitBackfaceVisibility: 'hidden',
                            }}
                        >
                            {table &&
                                table?.getHeaderGroups()?.length > 0 &&
                                table?.getHeaderGroups()?.map((headerGroup) => (
                                    <tr
                                        key={headerGroup.id}
                                        className="group/head"
                                    >
                                        {/* Left pinned headers */}
                                        {headerGroup.headers
                                            .filter(
                                                (header) => header.column.getIsPinned() === 'left'
                                            )
                                            .map((header) => (
                                                <th
                                                    key={header.id}
                                                    className={cn(
                                                        'sticky start-0 z-40',
                                                        headerCellCss(isCompact),
                                                        columnWidths?.[header.column.id] || ''
                                                    )}
                                                    style={{
                                                        width: header?.getSize?.(),
                                                        minWidth:
                                                            header?.column?.columnDef?.minSize ||
                                                            minColumnWidth,
                                                        maxWidth:
                                                            header?.column?.columnDef?.maxSize ||
                                                            maxColumnWidth,
                                                        insetInlineStart: `${header.column.getStart('left')}px`,
                                                        position: 'sticky',
                                                        transform: 'translate3d(0, 0, 0)',
                                                        WebkitTransform: 'translate3d(0, 0, 0)',
                                                        backfaceVisibility: 'hidden',
                                                        WebkitBackfaceVisibility: 'hidden',
                                                    }}
                                                    onClick={(e) => {
                                                        // Prevent click when resizing
                                                        if (header?.column?.getIsResizing?.()) {
                                                            e.preventDefault();
                                                            return;
                                                        }
                                                        if (onHeaderClick) {
                                                            onHeaderClick();
                                                        }
                                                    }}
                                                >
                                                    <div className="flex h-full items-center justify-between">
                                                        <div className="flex-1">
                                                            {header.isPlaceholder
                                                                ? null
                                                                : flexRender(
                                                                    header.column.columnDef
                                                                        .header,
                                                                    header.getContext()
                                                                )}
                                                        </div>
                                                        {header?.column?.getCanResize?.() && (
                                                            <ResizeHandle
                                                                header={header}
                                                                table={table}
                                                            />
                                                        )}
                                                    </div>
                                                </th>
                                            ))}

                                        {/* Regular headers */}
                                        {enableColumnReorder ? (
                                            <SortableContext
                                                items={reorderableColumnIds}
                                                strategy={horizontalListSortingStrategy}
                                            >
                                                {regularHeaders(headerGroup).map((header) => (
                                                    <SortableHeaderCell
                                                        key={header.id}
                                                        header={header}
                                                        table={table}
                                                        isCompact={isCompact}
                                                        columnWidths={columnWidths}
                                                        minColumnWidth={minColumnWidth}
                                                        maxColumnWidth={maxColumnWidth}
                                                        onHeaderClick={onHeaderClick}
                                                    />
                                                ))}
                                            </SortableContext>
                                        ) : (
                                            regularHeaders(headerGroup).map((header) => (
                                                <StaticHeaderCell
                                                    key={header.id}
                                                    header={header}
                                                    table={table}
                                                    isCompact={isCompact}
                                                    columnWidths={columnWidths}
                                                    minColumnWidth={minColumnWidth}
                                                    maxColumnWidth={maxColumnWidth}
                                                    onHeaderClick={onHeaderClick}
                                                />
                                            ))
                                        )}
                                    </tr>
                                ))}
                        </thead>
                        <tbody
                            className="[&_tr:last-child]:border-0"
                            style={{
                                transform: 'translate3d(0, 0, 0)',
                                WebkitTransform: 'translate3d(0, 0, 0)',
                                backfaceVisibility: 'hidden',
                                WebkitBackfaceVisibility: 'hidden',
                            }}
                        >
                            {table.getRowModel().rows.length === 0 && (
                                <tr>
                                    <td
                                        colSpan={table.getVisibleLeafColumns().length || 1}
                                        className="px-3 py-10 text-center text-body text-neutral-600"
                                    >
                                        {t('table.empty')}
                                    </td>
                                </tr>
                            )}
                            {table.getRowModel().rows.map((row) => (
                                <React.Fragment key={row.id}>
                                <tr
                                    // Most tables do not select rows and pass no selection to ask about.
                                    data-state={
                                        rowSelection && row.getIsSelected() ? 'selected' : undefined
                                    }
                                    className={cn('group/row border-b', onCellClick && 'cursor-pointer')}
                                    style={{
                                        transform: 'translate3d(0, 0, 0)',
                                        WebkitTransform: 'translate3d(0, 0, 0)',
                                        backfaceVisibility: 'hidden',
                                        WebkitBackfaceVisibility: 'hidden',
                                    }}
                                >
                                    {/* Left pinned cells */}
                                    {row.getLeftVisibleCells().map((cell) => (
                                        <td
                                            key={cell.id}
                                            className={cn(
                                                'sticky start-0 z-30',
                                                bodyCellCss(isCompact),
                                                columnWidths?.[cell.column.id] || ''
                                            )}
                                            style={{
                                                width: cell?.column?.getSize?.(),
                                                minWidth:
                                                    cell?.column?.columnDef?.minSize ||
                                                    minColumnWidth,
                                                maxWidth:
                                                    cell?.column?.columnDef?.maxSize ||
                                                    maxColumnWidth,
                                                insetInlineStart: `${cell.column.getStart('left')}px`,
                                                position: 'sticky',
                                                transform: 'translate3d(0, 0, 0)',
                                                WebkitTransform: 'translate3d(0, 0, 0)',
                                                backfaceVisibility: 'hidden',
                                                WebkitBackfaceVisibility: 'hidden',
                                            }}
                                            onClick={() => {
                                                if (onCellClick) {
                                                    onCellClick(
                                                        row.original,
                                                        cell.column.columnDef
                                                    );
                                                }
                                            }}
                                        >
                                            {flexRender(
                                                cell.column.columnDef.cell,
                                                cell.getContext()
                                            )}
                                        </td>
                                    ))}

                                    {/* Regular cells */}
                                    {row.getCenterVisibleCells().map((cell) => (
                                        <td
                                            key={cell.id}
                                            className={cn(
                                                'z-10',
                                                bodyCellCss(isCompact),
                                                columnWidths?.[cell.column.id] || ''
                                            )}
                                            style={{
                                                width: cell?.column?.getSize?.(),
                                                minWidth:
                                                    cell?.column?.columnDef?.minSize ||
                                                    minColumnWidth,
                                                maxWidth:
                                                    cell?.column?.columnDef?.maxSize ||
                                                    maxColumnWidth,
                                                transform: 'translate3d(0, 0, 0)',
                                                WebkitTransform: 'translate3d(0, 0, 0)',
                                                backfaceVisibility: 'hidden',
                                                WebkitBackfaceVisibility: 'hidden',
                                            }}
                                            onClick={() => {
                                                if (onCellClick) {
                                                    onCellClick(
                                                        row.original,
                                                        cell.column.columnDef
                                                    );
                                                }
                                            }}
                                        >
                                            {flexRender(
                                                cell.column.columnDef.cell,
                                                cell.getContext()
                                            )}
                                        </td>
                                    ))}
                                </tr>
                                {renderExpandedRow && (() => {
                                    const expanded = renderExpandedRow(row.original);
                                    if (!expanded) return null;
                                    const colCount = row.getVisibleCells().length;
                                    return (
                                        <tr>
                                            <td colSpan={colCount} className="border-b bg-neutral-50 p-0">
                                                {expanded}
                                            </td>
                                        </tr>
                                    );
                                })()}
                                </React.Fragment>
                            ))}
                        </tbody>
                    </table>
                </div>
            </div>
            <ChangeBatchDialog
                trigger={null}
                open={isChangeBatchOpen}
                onOpenChange={(open) => {
                    if (!open) closeAllDialogs();
                }}
            />

            <ExtendSessionDialog
                trigger={null}
                open={isExtendSessionOpen}
                onOpenChange={(open) => {
                    if (!open) closeAllDialogs();
                }}
            />

            <BulkExtendAccessDialog
                open={isBulkExtendAccessOpen}
                onOpenChange={(open) => {
                    if (!open) closeAllDialogs();
                }}
            />

            <ReRegisterDialog
                trigger={null}
                open={isReRegisterOpen}
                onOpenChange={(open) => {
                    if (!open) closeAllDialogs();
                }}
            />

            <TerminateRegistrationDialog
                trigger={null}
                open={isTerminateRegistrationOpen}
                onOpenChange={(open) => {
                    if (!open) closeAllDialogs();
                }}
            />

            <DeleteStudentDialog
                trigger={null}
                open={isDeleteOpen}
                onOpenChange={(open) => {
                    if (!open) closeAllDialogs();
                }}
            />
        </div>
    );

    if (!enableColumnReorder) return tableTree;

    return (
        <DndContext
            sensors={reorderSensors}
            collisionDetection={closestCenter}
            onDragEnd={handleHeaderDragEnd}
        >
            {tableTree}
        </DndContext>
    );
}

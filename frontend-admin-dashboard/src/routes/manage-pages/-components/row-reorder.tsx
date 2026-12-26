/**
 * Reordering for a long list of rows in the property panel: drag a row by its
 * handle, or type the position it should move to.
 *
 * Native drag events (as in PageCanvas), so a row drag never mixes with the
 * component library's dnd-kit drags.
 */
import { useState, type DragEvent, type KeyboardEvent } from 'react';
import { DotsSixVertical } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';

/** Where the item at `index` ends up after the item at `from` moves to `to`. */
export const indexAfterMove = (index: number, from: number, to: number): number => {
    if (index === from) return to;
    if (from < index && index <= to) return index - 1;
    if (to <= index && index < from) return index + 1;
    return index;
};

export const useRowDrag = (onMove: (from: number, to: number) => void) => {
    const [dragging, setDragging] = useState<number | null>(null);
    const [over, setOver] = useState<number | null>(null);
    const endDrag = () => {
        setDragging(null);
        setOver(null);
    };

    return {
        /** Spread on each row: every row is a drop target. */
        rowProps: (index: number) => ({
            'data-reorder-row': true,
            onDragOver: (e: DragEvent) => {
                if (dragging === null) return;
                e.preventDefault();
                e.dataTransfer.dropEffect = 'move';
                setOver(index);
            },
            onDrop: (e: DragEvent) => {
                if (dragging === null) return;
                e.preventDefault();
                onMove(dragging, index);
                endDrag();
            },
        }),
        /** Only the handle starts a drag, so selecting text in a row's inputs still works. */
        handleProps: (index: number) => ({
            draggable: true,
            onDragStart: (e: DragEvent) => {
                e.dataTransfer.effectAllowed = 'move';
                e.dataTransfer.setData('text/plain', String(index));
                // Show the whole row under the pointer, not just the handle.
                const row = e.currentTarget.closest('[data-reorder-row]');
                if (row) e.dataTransfer.setDragImage?.(row, 16, 16);
                setDragging(index);
            },
            onDragEnd: endDrag,
            onKeyDown: (e: KeyboardEvent) => {
                if (e.key !== 'ArrowUp' && e.key !== 'ArrowDown') return;
                e.preventDefault();
                onMove(index, e.key === 'ArrowUp' ? index - 1 : index + 1);
            },
        }),
        /** Marks the dragged row, and the side of the target row it will land on. */
        rowClassName: (index: number) =>
            cn(
                dragging === index && 'opacity-50',
                dragging !== null &&
                    over === index &&
                    dragging !== index &&
                    (dragging > index
                        ? 'border-t-2 border-t-primary-500'
                        : 'border-b-2 border-b-primary-500')
            ),
    };
};

export const DragHandle = ({
    label,
    ...props
}: { label: string } & ReturnType<ReturnType<typeof useRowDrag>['handleProps']>) => (
    // A span, not a <button>: Firefox will not start a drag from a button.
    <span
        role="button"
        tabIndex={0}
        aria-label={label}
        title={label}
        className="flex shrink-0 cursor-grab items-center rounded p-0.5 text-neutral-400 hover:bg-neutral-100 hover:text-neutral-700 active:cursor-grabbing"
        {...props}
    >
        <DotsSixVertical className="size-4" weight="bold" />
    </span>
);

/** The row's number; typing another one and pressing Enter (or leaving) moves the row there. */
export const PositionInput = ({
    index,
    total,
    label,
    onMove,
}: {
    index: number;
    total: number;
    label: string;
    onMove: (from: number, to: number) => void;
}) => {
    const [draft, setDraft] = useState<string | null>(null);
    const commit = () => {
        if (draft === null) return;
        setDraft(null);
        if (!draft) return;
        // Past either end means "first" / "last".
        const to = Math.min(Math.max(Number(draft), 1), total) - 1;
        if (to !== index) onMove(index, to);
    };
    return (
        <input
            type="text"
            inputMode="numeric"
            aria-label={label}
            title={label}
            value={draft ?? String(index + 1)}
            onFocus={(e) => e.currentTarget.select()}
            onClick={(e) => e.currentTarget.select()}
            onChange={(e) => setDraft(e.target.value.replace(/\D/g, ''))}
            onBlur={commit}
            onKeyDown={(e) => {
                // Leaving the box is what commits, so Enter moves exactly once.
                if (e.key === 'Enter') e.currentTarget.blur();
                if (e.key === 'Escape') setDraft(null);
            }}
            className="w-7 shrink-0 rounded border border-neutral-200 bg-white py-0.5 text-center text-caption text-neutral-600 focus:border-primary-500 focus:outline-none"
        />
    );
};

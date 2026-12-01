import { useCallback, useEffect, useRef } from 'react';
import type { PointerEvent as ReactPointerEvent, ReactNode } from 'react';
import { DotsSixVertical, X } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';

/**
 * A small panel that floats over the board and is dragged by its header
 * (finger or mouse), kept inside the board. Used by the classroom widgets —
 * nothing in it belongs to the scene, so it never makes the board "unsaved".
 *
 * The position is written straight to the node while dragging (no React
 * state), so a drag never re-renders the board.
 */
interface FloatingPanelProps {
    title: string;
    closeLabel: string;
    onClose: () => void;
    /** Where it opens, in pixels from the board's top-left corner. */
    initial: { x: number; y: number };
    className?: string;
    testId?: string;
    children: ReactNode;
}

export function FloatingPanel({
    title,
    closeLabel,
    onClose,
    initial,
    className,
    testId,
    children,
}: FloatingPanelProps) {
    const nodeRef = useRef<HTMLDivElement>(null);
    const position = useRef(initial);
    const drag = useRef<{ id: number; dx: number; dy: number } | null>(null);

    const apply = useCallback(() => {
        const node = nodeRef.current;
        if (!node) return;
        const parent = node.offsetParent as HTMLElement | null;
        const maxX = Math.max(0, (parent?.clientWidth ?? 0) - node.offsetWidth);
        const maxY = Math.max(0, (parent?.clientHeight ?? 0) - node.offsetHeight);
        const x = Math.min(maxX, Math.max(0, position.current.x));
        const y = Math.min(maxY, Math.max(0, position.current.y));
        position.current = { x, y };
        node.style.transform = `translate3d(${x}px, ${y}px, 0)`;
    }, []);

    useEffect(() => {
        apply();
        window.addEventListener('resize', apply);
        return () => window.removeEventListener('resize', apply);
    }, [apply]);

    const onPointerDown = (event: ReactPointerEvent<HTMLDivElement>) => {
        if ((event.target as Element).closest('button')) return;
        event.currentTarget.setPointerCapture?.(event.pointerId);
        drag.current = {
            id: event.pointerId,
            dx: event.clientX - position.current.x,
            dy: event.clientY - position.current.y,
        };
    };
    const onPointerMove = (event: ReactPointerEvent<HTMLDivElement>) => {
        const active = drag.current;
        if (!active || active.id !== event.pointerId) return;
        position.current = { x: event.clientX - active.dx, y: event.clientY - active.dy };
        apply();
    };
    const onPointerEnd = (event: ReactPointerEvent<HTMLDivElement>) => {
        if (drag.current?.id === event.pointerId) drag.current = null;
    };

    return (
        <div
            ref={nodeRef}
            role="group"
            aria-label={title}
            data-board-widget
            data-testid={testId}
            className={cn(
                'pointer-events-auto absolute top-0 z-30 flex max-w-full touch-none select-none flex-col overflow-hidden rounded-lg border border-neutral-200 bg-white shadow-lg ltr:left-0 rtl:left-0',
                className
            )}
            onContextMenu={(event) => event.preventDefault()}
        >
            <div
                className="flex cursor-grab items-center gap-2 border-b border-neutral-200 bg-neutral-50 py-1 pe-1 ps-2 active:cursor-grabbing"
                onPointerDown={onPointerDown}
                onPointerMove={onPointerMove}
                onPointerUp={onPointerEnd}
                onPointerCancel={onPointerEnd}
            >
                <DotsSixVertical size={18} className="shrink-0 text-neutral-400" aria-hidden />
                <span className="min-w-0 flex-1 truncate text-caption font-semibold text-neutral-600">
                    {title}
                </span>
                <MyButton
                    type="button"
                    buttonType="text"
                    layoutVariant="icon"
                    scale="large"
                    className="size-11 shrink-0 touch-manipulation text-neutral-600 hover:bg-neutral-200"
                    aria-label={closeLabel}
                    title={closeLabel}
                    onClick={onClose}
                >
                    <X size={20} />
                </MyButton>
            </div>
            <div className="touch-manipulation p-3">{children}</div>
        </div>
    );
}

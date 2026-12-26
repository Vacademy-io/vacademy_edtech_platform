import { useCallback, useEffect, useRef } from 'react';
import type { PointerEvent as ReactPointerEvent } from 'react';
import { ArrowsOutCardinal, CornersOut, X } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';

const MIN_SIZE = 96;

interface Box {
    x: number;
    y: number;
    width: number;
    height: number;
}

/**
 * A shade over part of the board, for showing work step by step: drag it to
 * move it, drag its corner to resize it. It covers the SCREEN, not the scene,
 * and only on this device — it is never saved and learners never see it.
 */
export function Curtain({ onClose }: { onClose: () => void }) {
    const { t } = useTranslation('classBoard');
    const nodeRef = useRef<HTMLDivElement>(null);
    const box = useRef<Box | null>(null);
    const drag = useRef<{
        id: number;
        mode: 'move' | 'size';
        startX: number;
        startY: number;
        from: Box;
    } | null>(null);

    const apply = useCallback(() => {
        const node = nodeRef.current;
        const parent = node?.offsetParent as HTMLElement | null;
        if (!node || !parent) return;
        const maxW = parent.clientWidth;
        const maxH = parent.clientHeight;
        // Opens over the lower part of the board.
        const now = box.current ?? {
            x: 0,
            y: Math.round(maxH * 0.4),
            width: maxW,
            height: Math.round(maxH * 0.6),
        };
        const width = Math.min(maxW, Math.max(MIN_SIZE, now.width));
        const height = Math.min(maxH, Math.max(MIN_SIZE, now.height));
        const x = Math.min(maxW - width, Math.max(0, now.x));
        const y = Math.min(maxH - height, Math.max(0, now.y));
        box.current = { x, y, width, height };
        node.style.transform = `translate3d(${x}px, ${y}px, 0)`;
        node.style.width = `${width}px`;
        node.style.height = `${height}px`;
        node.style.visibility = 'visible';
    }, []);

    useEffect(() => {
        apply();
        window.addEventListener('resize', apply);
        return () => window.removeEventListener('resize', apply);
    }, [apply]);

    const start = (mode: 'move' | 'size') => (event: ReactPointerEvent<HTMLElement>) => {
        if (!box.current) return;
        if (mode === 'move' && (event.target as Element).closest('button, [data-curtain-size]'))
            return;
        event.stopPropagation();
        event.currentTarget.setPointerCapture?.(event.pointerId);
        drag.current = {
            id: event.pointerId,
            mode,
            startX: event.clientX,
            startY: event.clientY,
            from: box.current,
        };
    };
    const move = (event: ReactPointerEvent<HTMLElement>) => {
        const active = drag.current;
        if (!active || active.id !== event.pointerId) return;
        const dx = event.clientX - active.startX;
        const dy = event.clientY - active.startY;
        box.current =
            active.mode === 'move'
                ? { ...active.from, x: active.from.x + dx, y: active.from.y + dy }
                : {
                      ...active.from,
                      width: active.from.width + dx,
                      height: active.from.height + dy,
                  };
        apply();
    };
    const end = (event: ReactPointerEvent<HTMLElement>) => {
        if (drag.current?.id === event.pointerId) drag.current = null;
    };

    return (
        <div
            ref={nodeRef}
            role="group"
            aria-label={t('curtain.title')}
            data-board-widget
            data-testid="board-curtain"
            // Placed and sized by apply(); hidden until it first runs.
            className="pointer-events-auto invisible absolute top-0 z-20 flex cursor-grab touch-none select-none items-start justify-between rounded-lg bg-neutral-800 p-2 text-neutral-50 shadow-lg active:cursor-grabbing ltr:left-0 rtl:left-0"
            onPointerDown={start('move')}
            onPointerMove={move}
            onPointerUp={end}
            onPointerCancel={end}
            onContextMenu={(event) => event.preventDefault()}
        >
            <span className="flex items-center gap-2 px-2 py-3 text-caption font-semibold text-neutral-300">
                <ArrowsOutCardinal size={18} aria-hidden />
                {t('curtain.hint')}
            </span>
            <MyButton
                type="button"
                buttonType="text"
                layoutVariant="icon"
                scale="large"
                className="size-11 shrink-0 touch-manipulation rounded-full text-neutral-50 hover:bg-neutral-50/15"
                aria-label={t('curtain.close')}
                title={t('curtain.close')}
                onClick={onClose}
            >
                <X size={22} />
            </MyButton>
            <span
                data-curtain-size
                role="presentation"
                className="absolute bottom-0 end-0 flex size-12 cursor-nwse-resize items-center justify-center rounded-lg text-neutral-300 hover:bg-neutral-50/15"
                title={t('curtain.resize')}
                onPointerDown={start('size')}
                onPointerMove={move}
                onPointerUp={end}
                onPointerCancel={end}
            >
                <CornersOut size={22} aria-hidden />
            </span>
        </div>
    );
}

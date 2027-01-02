import { useCallback, useEffect, useRef } from 'react';
import type { CSSProperties, PointerEvent as ReactPointerEvent } from 'react';
import {
    INK_ERASER_RADIUS,
    appendPoint,
    createStroke,
    drawStroke,
    drawStrokes,
    eraseAt,
    toNormalizedPoint,
} from './ink-model';
import type { InkStroke, InkTool } from './ink-model';

/**
 * InkCanvas — the pen layer drawn over a slide. Canvas 2D + pointer events
 * only (mouse, touch and stylus all arrive as pointer events).
 *
 * The parent owns the strokes (controlled component) and tells the layer where
 * the letterboxed slide sits (`rect`, in pixels relative to the positioned
 * parent). Because the parent passes the rect, this module needs no
 * ResizeObserver: it simply redraws whenever the rect changes.
 *
 * Reused by the classroom panel bundle (Chrome 66): no app imports, no CSS
 * logical properties, no APIs newer than that without a guard. Layout is
 * inline `style` on purpose — the values are dynamic and Tailwind's logical
 * utilities do not exist on that browser.
 */
export interface InkRect {
    left: number;
    top: number;
    width: number;
    height: number;
}

export interface InkCanvasProps {
    /** The slide rect inside the positioned parent, in CSS pixels. */
    rect: InkRect | null;
    strokes: InkStroke[];
    tool: InkTool;
    /** "#rrggbb" used for new pen / highlighter strokes. */
    color: string;
    /** Optional width override (fraction of slide width) for new strokes. */
    strokeWidth?: number;
    /** Called with the full next list after a stroke is added or erased. */
    onChange: (next: InkStroke[]) => void;
    zIndex?: number;
}

const CANVAS_STYLE: CSSProperties = {
    position: 'absolute',
    left: 0,
    top: 0,
    width: '100%',
    height: '100%',
    pointerEvents: 'none',
};

function pixelRatio(): number {
    const ratio = typeof window !== 'undefined' ? window.devicePixelRatio : 1;
    return ratio && ratio > 0 ? ratio : 1;
}

function sizeCanvas(canvas: HTMLCanvasElement, width: number, height: number, ratio: number) {
    const pxW = Math.max(1, Math.round(width * ratio));
    const pxH = Math.max(1, Math.round(height * ratio));
    if (canvas.width !== pxW) canvas.width = pxW;
    if (canvas.height !== pxH) canvas.height = pxH;
}

export function InkCanvas({
    rect,
    strokes,
    tool,
    color,
    strokeWidth,
    onChange,
    zIndex,
}: InkCanvasProps) {
    const wrapRef = useRef<HTMLDivElement | null>(null);
    const baseRef = useRef<HTMLCanvasElement | null>(null);
    const liveRef = useRef<HTMLCanvasElement | null>(null);
    // The newest stroke list, updated synchronously so a fast eraser drag never
    // works from a stale copy while the parent re-renders.
    const strokesRef = useRef<InkStroke[]>(strokes);
    const activePointer = useRef<number | null>(null);
    const liveStroke = useRef<InkStroke | null>(null);
    const frame = useRef<number | null>(null);
    const onChangeRef = useRef(onChange);
    onChangeRef.current = onChange;

    const width = rect ? rect.width : 0;
    const height = rect ? rect.height : 0;

    // Committed strokes: redraw on any change and on every resize.
    useEffect(() => {
        strokesRef.current = strokes;
        const canvas = baseRef.current;
        if (!canvas || width <= 0 || height <= 0) return;
        const ratio = pixelRatio();
        sizeCanvas(canvas, width, height, ratio);
        const ctx = canvas.getContext('2d');
        if (!ctx) return;
        ctx.setTransform(ratio, 0, 0, ratio, 0, 0);
        drawStrokes(ctx, strokes, width, height);
    }, [strokes, width, height]);

    const drawLive = useCallback(() => {
        frame.current = null;
        const canvas = liveRef.current;
        if (!canvas || width <= 0 || height <= 0) return;
        const ratio = pixelRatio();
        sizeCanvas(canvas, width, height, ratio);
        const ctx = canvas.getContext('2d');
        if (!ctx) return;
        ctx.setTransform(ratio, 0, 0, ratio, 0, 0);
        ctx.clearRect(0, 0, width, height);
        if (liveStroke.current) drawStroke(ctx, liveStroke.current, width, height);
    }, [width, height]);

    const requestLiveDraw = useCallback(() => {
        if (frame.current !== null) return;
        frame.current = window.requestAnimationFrame(drawLive);
    }, [drawLive]);

    useEffect(() => {
        // Keep the in-progress stroke in place if the stage resizes mid-stroke.
        drawLive();
    }, [drawLive]);

    useEffect(() => {
        return () => {
            if (frame.current !== null) window.cancelAnimationFrame(frame.current);
        };
    }, []);

    const commitLive = useCallback(() => {
        const stroke = liveStroke.current;
        liveStroke.current = null;
        if (stroke && stroke.p.length >= 2) {
            // Paint it onto the committed canvas first so there is no flicker
            // between clearing the live layer and the parent's re-render.
            const base = baseRef.current;
            const ctx = base ? base.getContext('2d') : null;
            if (ctx && width > 0 && height > 0) drawStroke(ctx, stroke, width, height);
            const next = strokesRef.current.concat([stroke]);
            strokesRef.current = next;
            onChangeRef.current(next);
        }
        drawLive();
    }, [drawLive, width, height]);

    // Switching tool (or unmounting the tool) mid-stroke must not lose the stroke.
    useEffect(() => {
        return () => {
            if (liveStroke.current) commitLive();
            activePointer.current = null;
        };
    }, [tool, commitLive]);

    const drawing = tool !== 'pointer';

    const pointAt = (clientX: number, clientY: number): [number, number] | null => {
        const el = wrapRef.current;
        if (!el) return null;
        const box = el.getBoundingClientRect();
        if (!(box.width > 0) || !(box.height > 0)) return null;
        return toNormalizedPoint(clientX, clientY, box);
    };

    const eraseAtPoint = (x: number, y: number) => {
        const aspect = height > 0 ? width / height : 16 / 9;
        const next = eraseAt(strokesRef.current, x, y, INK_ERASER_RADIUS, aspect);
        if (next !== strokesRef.current) {
            strokesRef.current = next;
            onChangeRef.current(next);
        }
    };

    const handleDown = (e: ReactPointerEvent<HTMLDivElement>) => {
        if (!drawing) return;
        // Stop the event here so the slide underneath never sees a tap/swipe.
        e.preventDefault();
        e.stopPropagation();
        // One pointer at a time: a resting palm or second finger is ignored.
        if (activePointer.current !== null) return;
        if (e.pointerType === 'mouse' && e.button !== 0) return;
        const point = pointAt(e.clientX, e.clientY);
        if (!point) return;
        activePointer.current = e.pointerId;
        try {
            e.currentTarget.setPointerCapture(e.pointerId);
        } catch (err) {
            // Capture is a nicety (keeps the stroke alive outside the slide).
        }
        if (tool === 'eraser') {
            eraseAtPoint(point[0], point[1]);
            return;
        }
        const stroke = createStroke(tool === 'hl' ? 'hl' : 'pen', color, strokeWidth);
        appendPoint(stroke, point[0], point[1]);
        liveStroke.current = stroke;
        requestLiveDraw();
    };

    const handleMove = (e: ReactPointerEvent<HTMLDivElement>) => {
        if (!drawing) return;
        e.stopPropagation();
        if (activePointer.current !== e.pointerId) return;
        e.preventDefault();
        const native = e.nativeEvent;
        // Coalesced events give the full-rate stylus path (Chrome 58+).
        const coalesced =
            typeof native.getCoalescedEvents === 'function' ? native.getCoalescedEvents() : null;
        const events: Array<{ clientX: number; clientY: number }> =
            coalesced && coalesced.length ? coalesced : [native];
        const el = wrapRef.current;
        if (!el) return;
        const box = el.getBoundingClientRect();
        if (!(box.width > 0) || !(box.height > 0)) return;
        let changed = false;
        for (let i = 0; i < events.length; i++) {
            const ev = events[i] as { clientX: number; clientY: number };
            const point = toNormalizedPoint(ev.clientX, ev.clientY, box);
            if (tool === 'eraser') {
                eraseAtPoint(point[0], point[1]);
            } else if (liveStroke.current) {
                if (appendPoint(liveStroke.current, point[0], point[1])) changed = true;
            }
        }
        if (changed) requestLiveDraw();
    };

    const handleEnd = (e: ReactPointerEvent<HTMLDivElement>) => {
        if (!drawing) return;
        e.stopPropagation();
        if (activePointer.current !== e.pointerId) return;
        activePointer.current = null;
        try {
            e.currentTarget.releasePointerCapture(e.pointerId);
        } catch (err) {
            // Already released.
        }
        commitLive();
    };

    if (!rect || width <= 0 || height <= 0) return null;

    const wrapStyle: CSSProperties = {
        position: 'absolute',
        left: rect.left,
        top: rect.top,
        width: rect.width,
        height: rect.height,
        zIndex: zIndex,
        // `none` while drawing: the browser must not scroll, zoom or swipe-back.
        touchAction: drawing ? 'none' : 'auto',
        pointerEvents: drawing ? 'auto' : 'none',
        cursor: drawing ? (tool === 'eraser' ? 'cell' : 'crosshair') : 'default',
        userSelect: 'none',
        WebkitUserSelect: 'none',
    };

    return (
        <div
            ref={wrapRef}
            style={wrapStyle}
            data-ink-tool={tool}
            onPointerDown={handleDown}
            onPointerMove={handleMove}
            onPointerUp={handleEnd}
            onPointerCancel={handleEnd}
            // A stroke also ends in a `click`; keep it from reaching a slide
            // underneath that treats clicks as "next".
            onClick={(e) => {
                if (drawing) e.stopPropagation();
            }}
            onContextMenu={(e) => {
                if (drawing) e.preventDefault();
            }}
        >
            <canvas ref={baseRef} style={CANVAS_STYLE} />
            <canvas ref={liveRef} style={CANVAS_STYLE} />
        </div>
    );
}

import { useEffect, useRef, useState } from 'react';
import type { PDFDocumentProxy } from 'pdfjs-dist';
import { Spinner, WarningCircle } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import type { TeachStageProps } from '../teach-stage';
import { openPdf, pdfPageSize, renderPdfPage } from './pdf-document';
import { clampPageIndex, fitPageRect, pageBackingSize } from './pdf-fit';
import type { Size } from './pdf-fit';

/**
 * PDF stage for Teach: one page at a time, shown whole (fit-to-page) and
 * rendered at device pixels on a canvas. One page is one "slide" for the
 * class-notes API: step index === page index (0-based), and ink is keyed by
 * that page index and normalised to the page rect as shown here.
 *
 * Fit-to-page only (no zoom or pan), so the ink rect is always exactly the
 * page. There is no download, print or open-elsewhere control: the page only
 * ever exists as a canvas.
 */
const RESIZE_SETTLE_MS = 120;
const CACHE_LIMIT = 6;

export default function PdfTeachStage({
    source,
    initialIndex,
    controlsRef,
    onStep,
    renderInk,
}: TeachStageProps) {
    const { t } = useTranslation('classNotes');
    const boxRef = useRef<HTMLDivElement>(null);
    const canvasRef = useRef<HTMLCanvasElement>(null);
    const [doc, setDoc] = useState<PDFDocumentProxy | null>(null);
    const [failed, setFailed] = useState(false);
    const [index, setIndex] = useState(0);
    const [box, setBox] = useState<Size | null>(null);
    // The current page's own size — pages may differ in size and orientation.
    const [pageSize, setPageSize] = useState<(Size & { index: number }) | null>(null);
    // Which page the canvas is showing right now (null while a page is loading).
    const [shown, setShown] = useState<number | null>(null);
    const [pageFailed, setPageFailed] = useState(false);
    const cache = useRef(new Map<string, Promise<HTMLCanvasElement>>());
    const initialIndexRef = useRef(initialIndex);
    const onStepRef = useRef(onStep);
    onStepRef.current = onStep;

    const pageCount = doc ? doc.numPages : 0;

    // Open the document and land on the saved page.
    useEffect(() => {
        let cancelled = false;
        setDoc(null);
        setFailed(false);
        setShown(null);
        cache.current.clear();
        openPdf(source).then(
            (opened) => {
                if (cancelled) return;
                setIndex(clampPageIndex(initialIndexRef.current, opened.numPages));
                setDoc(opened);
            },
            () => {
                if (!cancelled) setFailed(true);
            }
        );
        return () => {
            cancelled = true;
        };
    }, [source]);

    // Navigation for the Teach player (keys, toolbar, tap, swipe).
    useEffect(() => {
        if (!pageCount) return;
        controlsRef.current = {
            go: (delta) => setIndex((current) => clampPageIndex(current + delta, pageCount)),
        };
        return () => {
            controlsRef.current = null;
        };
    }, [controlsRef, pageCount]);

    useEffect(() => {
        if (!pageCount) return;
        onStepRef.current({
            index,
            slideIndex: index,
            stepCount: pageCount,
            slideCount: pageCount,
        });
    }, [index, pageCount]);

    // Track the stage size so the page (and the ink on it) re-fits on resize.
    useEffect(() => {
        const el = boxRef.current;
        if (!el) return;
        const measure = () => {
            const width = el.clientWidth;
            const height = el.clientHeight;
            if (!width || !height) return;
            setBox((old) =>
                old && old.width === width && old.height === height ? old : { width, height }
            );
        };
        measure();
        if (typeof ResizeObserver === 'undefined') {
            window.addEventListener('resize', measure);
            return () => window.removeEventListener('resize', measure);
        }
        const observer = new ResizeObserver(measure);
        observer.observe(el);
        return () => observer.disconnect();
    }, []);

    // The current page's size.
    useEffect(() => {
        if (!doc) return;
        let cancelled = false;
        setPageFailed(false);
        pdfPageSize(doc, index).then(
            (size) => {
                if (!cancelled) setPageSize({ index, width: size.width, height: size.height });
            },
            () => {
                if (!cancelled) setPageFailed(true);
            }
        );
        return () => {
            cancelled = true;
        };
    }, [doc, index]);

    const rect = box && pageSize && pageSize.index === index ? fitPageRect(box, pageSize) : null;
    const rectWidth = rect ? rect.width : 0;
    const rectHeight = rect ? rect.height : 0;

    // Paint the page. Rendering happens off screen and is copied over when
    // done, so a resize never shows a half-drawn page; neighbours are rendered
    // ahead so the next page is instant.
    useEffect(() => {
        if (!doc || !rectWidth || !rectHeight) return;
        let cancelled = false;
        const store = cache.current;
        const paint = (pageIndex: number, width: number, height: number) => {
            const key = `${pageIndex}:${width}x${height}`;
            let job = store.get(key);
            if (!job) {
                job = renderPdfPage(doc, pageIndex, width, height);
                store.set(key, job);
                job.catch(() => store.delete(key));
                while (store.size > CACHE_LIMIT) {
                    const oldest = store.keys().next().value;
                    if (oldest === undefined) break;
                    store.delete(oldest);
                }
            }
            return job;
        };
        const ratio = window.devicePixelRatio || 1;
        const run = () => {
            const backing = pageBackingSize({ width: rectWidth, height: rectHeight }, ratio);
            paint(index, backing.width, backing.height).then(
                (bitmap) => {
                    const canvas = canvasRef.current;
                    const context = canvas ? canvas.getContext('2d') : null;
                    if (cancelled || !canvas || !context) return;
                    canvas.width = bitmap.width;
                    canvas.height = bitmap.height;
                    context.drawImage(bitmap, 0, 0);
                    setShown(index);
                    // Warm the pages next to this one, each at its own fit.
                    [index + 1, index - 1].forEach((near) => {
                        if (near < 0 || near >= doc.numPages || !box) return;
                        pdfPageSize(doc, near)
                            .then((size) => {
                                const fit = fitPageRect(box, size);
                                if (cancelled || !fit) return;
                                const px = pageBackingSize(fit, ratio);
                                return paint(near, px.width, px.height);
                            })
                            .catch(() => undefined);
                    });
                },
                () => {
                    if (!cancelled) setPageFailed(true);
                }
            );
        };
        // A new page paints at once; a resize of the page already on screen
        // waits for the size to settle (the old bitmap is stretched meanwhile).
        const timer = window.setTimeout(run, shown === index ? RESIZE_SETTLE_MS : 0);
        return () => {
            cancelled = true;
            window.clearTimeout(timer);
        };
        // `shown` and `box` are read at start only; they must not restart a paint.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [doc, index, rectWidth, rectHeight]);

    const ready = shown === index && !!rect;

    return (
        <div
            ref={boxRef}
            className="relative size-full overflow-hidden bg-neutral-900"
            // No "save image" route to the page through the context menu.
            onContextMenu={(e) => e.preventDefault()}
        >
            {rect && (
                <canvas
                    ref={canvasRef}
                    role="img"
                    aria-label={t('pdf.pageAlt', { number: index + 1 })}
                    className={cn('absolute bg-white', !ready && 'opacity-0')}
                    // The page's fitted rect — measured, so it rides an inline style.
                    style={{
                        left: rect.left,
                        top: rect.top,
                        width: rect.width,
                        height: rect.height,
                    }}
                />
            )}
            {(failed || pageFailed) && (
                <div className="absolute inset-0 flex flex-col items-center justify-center gap-2 text-neutral-300">
                    <WarningCircle size={32} className="text-danger-500" />
                    <p className="text-body">
                        {failed ? t('pdf.loadFailed') : t('pdf.pageFailed')}
                    </p>
                </div>
            )}
            {!ready && !failed && !pageFailed && (
                <div
                    className="absolute inset-0 flex items-center justify-center text-neutral-400"
                    role="status"
                    aria-label={t('pdf.loadingPage')}
                >
                    <Spinner size={28} className="animate-spin" />
                </div>
            )}
            {renderInk(ready ? rect : null)}
        </div>
    );
}

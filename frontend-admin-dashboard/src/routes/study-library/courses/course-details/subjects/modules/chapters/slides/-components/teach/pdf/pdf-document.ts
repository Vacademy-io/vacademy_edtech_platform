import * as pdfjs from 'pdfjs-dist';
import type { PDFDocumentLoadingTask, PDFDocumentProxy } from 'pdfjs-dist';
import { PDF_WORKER_URL } from '@/constants/urls';

/**
 * Opens a PDF with the pdf.js build and worker the app already ships (the same
 * worker URL the slide PDF viewer uses). One open document per URL, shared by
 * the page count and the Teach stage; `closePdf` frees it when Teach closes.
 *
 * Loaded only when a teacher presses Teach on a PDF (dynamic import), and never
 * part of the classroom panel bundle.
 */
const openDocuments = new Map<
    string,
    { task: PDFDocumentLoadingTask; promise: Promise<PDFDocumentProxy> }
>();

export function openPdf(url: string): Promise<PDFDocumentProxy> {
    let entry = openDocuments.get(url);
    if (!entry) {
        pdfjs.GlobalWorkerOptions.workerSrc = PDF_WORKER_URL;
        // isEvalSupported:false — never compile font programs with eval.
        const task = pdfjs.getDocument({ url, isEvalSupported: false });
        const created = { task, promise: task.promise };
        entry = created;
        openDocuments.set(url, created);
        // A failed load must not be remembered: the next try starts fresh.
        created.promise.catch(() => {
            if (openDocuments.get(url) === created) openDocuments.delete(url);
        });
    }
    return entry.promise;
}

export function closePdf(url: string): void {
    const entry = openDocuments.get(url);
    if (!entry) return;
    openDocuments.delete(url);
    void entry.task.destroy().catch(() => undefined);
}

/** Page count, as the Teach player's "how many units" for a PDF. */
export async function countPdfPages(url: string): Promise<number> {
    let doc: PDFDocumentProxy;
    try {
        doc = await openPdf(url);
    } catch (error) {
        throw new Error('loadFailed');
    }
    if (!(doc.numPages > 0)) throw new Error('empty');
    return doc.numPages;
}

/** Renders one page (0-based) into a new canvas of exactly `width` × `height` pixels. */
export async function renderPdfPage(
    doc: PDFDocumentProxy,
    pageIndex: number,
    width: number,
    height: number
): Promise<HTMLCanvasElement> {
    const page = await doc.getPage(pageIndex + 1);
    const base = page.getViewport({ scale: 1 });
    const viewport = page.getViewport({ scale: width / base.width });
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const context = canvas.getContext('2d');
    if (!context) throw new Error('no 2d context');
    await page.render({ canvasContext: context, viewport }).promise;
    return canvas;
}

/** A page's size at scale 1 (already turned by the page's own rotation). */
export async function pdfPageSize(
    doc: PDFDocumentProxy,
    pageIndex: number
): Promise<{ width: number; height: number }> {
    const page = await doc.getPage(pageIndex + 1);
    const viewport = page.getViewport({ scale: 1 });
    return { width: viewport.width, height: viewport.height };
}

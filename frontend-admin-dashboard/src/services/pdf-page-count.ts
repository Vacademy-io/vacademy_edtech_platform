import * as pdfjs from 'pdfjs-dist';

pdfjs.GlobalWorkerOptions.workerSrc = `//cdnjs.cloudflare.com/ajax/libs/pdf.js/${pdfjs.version}/pdf.worker.min.js`;

/**
 * How many pages a submitted answer sheet has, from its public URL.
 *
 * The AI copy-check is priced per page, so the confirm dialog needs the count
 * before the run starts. An image upload, an unreadable PDF or a network
 * failure all count as one page: the quote must never block the teacher, and
 * the backend bills from the page count the OCR actually processed anyway.
 */
export const countPdfPages = async (url: string): Promise<number> => {
    if (!url) return 1;
    try {
        const response = await fetch(url);
        const type = (response.headers.get('content-type') || '').toLowerCase();
        const buffer = await response.arrayBuffer();
        const looksLikePdf =
            type.includes('pdf') ||
            String.fromCharCode(...new Uint8Array(buffer.slice(0, 5))) === '%PDF-';
        if (!looksLikePdf) return 1;
        const pdf = await pdfjs.getDocument({ data: buffer }).promise;
        return Math.max(1, pdf.numPages);
    } catch {
        return 1;
    }
};

/** The tag the AI checker writes into a checked copy (ai_service annotator.py). */
const CHECKED_COPY_KEYWORD = 'checked-answer-copy';
/** What a checked copy is called when downloaded one at a time. */
const CHECKED_COPY_NAME = /evaluated-copy-/i;

/**
 * Page count of an answer copy picked for upload, and whether it is a copy the
 * AI has already checked. Sent in again, its red marks are read as part of the
 * answer, so the upload screens warn. Never throws: an unreadable file counts as
 * one page and is judged by its name alone.
 */
export const inspectAnswerPdf = async (
    file: File
): Promise<{ pages: number; alreadyChecked: boolean }> => {
    const named = CHECKED_COPY_NAME.test(file.name);
    try {
        const pdf = await pdfjs.getDocument({ data: await file.arrayBuffer() }).promise;
        const pages = Math.max(1, pdf.numPages);
        let tagged = false;
        try {
            const { info } = await pdf.getMetadata();
            const keywords = (info as { Keywords?: unknown } | undefined)?.Keywords;
            tagged = typeof keywords === 'string' && keywords.includes(CHECKED_COPY_KEYWORD);
        } catch {
            tagged = false;
        }
        return { pages, alreadyChecked: named || tagged };
    } catch {
        return { pages: 1, alreadyChecked: named };
    }
};

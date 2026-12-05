import { getPublicUrl } from '@/services/upload_file';
import { DEFAULT_ASPECT, safeAspect } from '@/components/common/class-board/board-placement';
import { defaultEmbedAspect } from '@/components/common/class-board/board-kinds';
import type { BoardEmbedData } from '@/components/common/class-board/board-scene';

/** A4 portrait, for a PDF whose first page cannot be measured. */
const PDF_FALLBACK_ASPECT = 210 / 297;

/**
 * The proportions a lecture is placed at: the deck's real slide size (from its
 * manifest), the PDF's first page, 16:9 for a video, and a fixed shape per
 * kind for the rest (board-kinds.ts). Never rejects — a lecture
 * that cannot be measured is placed at the default and shows its own error.
 */
export async function embedAspect(data: BoardEmbedData): Promise<number> {
    try {
        if (data.kind === 'deck') {
            const base = data.source.base_url.endsWith('/')
                ? data.source.base_url
                : `${data.source.base_url}/`;
            const response = await fetch(`${base}manifest.json`);
            if (!response.ok) return DEFAULT_ASPECT;
            const manifest = (await response.json()) as { aspect?: { w?: number; h?: number } };
            const w = manifest.aspect?.w;
            const h = manifest.aspect?.h;
            return w && h ? safeAspect(w / h) : DEFAULT_ASPECT;
        }
        if (data.kind === 'pdf') {
            const url = await getPublicUrl(data.source.file_id);
            if (!url) return PDF_FALLBACK_ASPECT;
            // pdf.js loads only now (shared with the Teach stage's open documents).
            const pdf = await import(
                '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-components/teach/pdf/pdf-document'
            );
            const doc = await pdf.openPdf(url);
            const size = await pdf.pdfPageSize(doc, 0);
            return safeAspect(size.width / size.height);
        }
    } catch (error) {
        return data.kind === 'pdf' ? PDF_FALLBACK_ASPECT : DEFAULT_ASPECT;
    }
    return defaultEmbedAspect(data.kind);
}

import { resolveVideoSourceType } from '@/utils/video-source-type';
import type { BoardEmbedData, BoardEmbedKind } from './board-scene';

/**
 * Which lecture slides a board can host in this phase, and the content
 * reference each becomes: animated decks (PPT_ANIM), PDFs and uploaded
 * videos. Pure — see the tests.
 */

export interface LibrarySlideLike {
    id?: string | null;
    title?: string | null;
    status?: string | null;
    source_type?: string | null;
    slide_order?: number | null;
    document_slide?: {
        type?: string | null;
        title?: string | null;
        data?: string | null;
        published_data?: string | null;
    } | null;
    video_slide?: {
        title?: string | null;
        url?: string | null;
        published_url?: string | null;
        source_type?: string | null;
    } | null;
}

export interface BoardLibraryItem {
    slideId: string;
    chapterId: string | null;
    title: string;
    kind: BoardEmbedKind;
    /** Ready to store on the element (position at the start). */
    data: BoardEmbedData;
}

function isGone(status: string | null | undefined): boolean {
    return (status || '').toUpperCase() === 'DELETED';
}

/**
 * The file a staff member sees for a document slide: the published one when
 * the slide is published, else the draft, falling back to the published file
 * (a draft can hold a null `data`) — the same rule the slide viewer applies.
 */
function staffDocumentData(slide: LibrarySlideLike): string {
    const doc = slide.document_slide;
    if (!doc) return '';
    if ((slide.status || '').toUpperCase() === 'PUBLISHED') return doc.published_data || '';
    return doc.data || doc.published_data || '';
}

/** The board item for a slide, or null when the board cannot host it. */
export function boardItemForSlide(
    slide: LibrarySlideLike | null | undefined,
    chapterId: string | null
): BoardLibraryItem | null {
    if (!slide || !slide.id || isGone(slide.status)) return null;
    const type = (slide.source_type || '').toUpperCase();
    const base = { slide_id: slide.id, chapter_id: chapterId };

    if (type === 'DOCUMENT') {
        const docType = (slide.document_slide?.type || '').toUpperCase();
        const data = staffDocumentData(slide).trim();
        if (!data) return null;
        const title = slide.title || slide.document_slide?.title || '';
        if (docType === 'PPT_ANIM') {
            return {
                slideId: slide.id,
                chapterId,
                title,
                kind: 'deck',
                data: {
                    ...base,
                    title,
                    kind: 'deck',
                    source: { base_url: data },
                    state: { index: 0 },
                },
            };
        }
        if (docType === 'PDF') {
            return {
                slideId: slide.id,
                chapterId,
                title,
                kind: 'pdf',
                data: {
                    ...base,
                    title,
                    kind: 'pdf',
                    source: { file_id: data },
                    state: { page: 0 },
                },
            };
        }
        return null;
    }

    if (type === 'VIDEO') {
        const video = slide.video_slide;
        if (!video) return null;
        // Uploaded files only: linked videos (YouTube, Vimeo) have no player
        // the board can drive yet.
        if (resolveVideoSourceType(video) !== 'FILE_ID') return null;
        const published = (slide.status || '').toUpperCase() === 'PUBLISHED';
        const url = (
            (published ? video.published_url || video.url : video.url || video.published_url) || ''
        ).trim();
        if (!url) return null;
        const title = slide.title || video.title || '';
        return {
            slideId: slide.id,
            chapterId,
            title,
            kind: 'video',
            data: {
                ...base,
                title,
                kind: 'video',
                source: { url, source_type: 'FILE_ID' },
                state: { t: 0 },
            },
        };
    }
    return null;
}

/** Hostable slides of one chapter, in lecture order. */
export function boardItemsForSlides(
    slides: readonly LibrarySlideLike[] | null | undefined,
    chapterId: string | null
): BoardLibraryItem[] {
    return (slides || [])
        .slice()
        .sort((a, b) => (a?.slide_order ?? 0) - (b?.slide_order ?? 0))
        .map((slide) => boardItemForSlide(slide, chapterId))
        .filter((item): item is BoardLibraryItem => item !== null);
}

/** Case-insensitive "title contains every word typed". */
export function matchesSearch(title: string, query: string): boolean {
    const words = query.trim().toLowerCase().split(/\s+/).filter(Boolean);
    if (!words.length) return true;
    const haystack = (title || '').toLowerCase();
    return words.every((word) => haystack.indexOf(word) >= 0);
}

/** "DEFAULT" names are placeholders the app hides (courses with fewer levels). */
export function isPlaceholderName(name: string | null | undefined): boolean {
    const value = (name || '').trim();
    return !value || value.toUpperCase() === 'DEFAULT';
}

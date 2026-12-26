import { resolveVideoSourceType } from '@/utils/video-source-type';
import type { BoardEmbedData, BoardEmbedKind } from './board-scene';

/**
 * Every live slide of a lecture as something the board can take: a live item
 * (a deck, a PDF, a video, a page, a question…), a whiteboard slide brought in
 * as drawing, or — for a slide the board has no player for — a card that opens
 * the slide in its own viewer. Nothing in a lecture is left out. Pure — see
 * the tests.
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
        embedded_type?: string | null;
    } | null;
    html_video_slide?: { ai_gen_video_id?: string | null } | null;
    audio_slide?: {
        source_type?: string | null;
        audio_file_id?: string | null;
        published_audio_file_id?: string | null;
        external_url?: string | null;
    } | null;
    question_slide?: unknown;
    quiz_slide?: unknown;
}

/** What the drawer shows as an item's type (also its icon and its wording). */
export type LibraryItemType =
    | 'deck'
    | 'pdf'
    | 'video'
    | 'youtube'
    | 'ai_video'
    | 'audio'
    | 'html'
    | 'doc'
    | 'question'
    | 'quiz'
    | 'presentation'
    | 'assignment'
    | 'assessment'
    | 'code'
    | 'jupyter'
    | 'scratch'
    | 'scorm'
    | 'spreadsheet'
    | 'split'
    | 'discussion'
    | 'activity'
    | 'other';

/** The drawer's filter chips. */
export type LibraryFilter = 'decks' | 'pdfs' | 'videos' | 'pages' | 'questions' | 'other';
export const LIBRARY_FILTERS: readonly LibraryFilter[] = [
    'decks',
    'pdfs',
    'videos',
    'pages',
    'questions',
    'other',
];

export interface BoardLibraryItem {
    slideId: string;
    chapterId: string | null;
    title: string;
    /** `presentation`: a whiteboard slide, added as drawing (never an embed). */
    kind: BoardEmbedKind | 'presentation';
    type: LibraryItemType;
    filter: LibraryFilter;
    /** Ready to store on the element (position at the start); null for a drawing. */
    data: BoardEmbedData | null;
    /** The whiteboard file of a `presentation` item. */
    drawingFileId?: string;
}

function isGone(status: string | null | undefined): boolean {
    return (status || '').toUpperCase() === 'DELETED';
}

function isPublished(slide: LibrarySlideLike): boolean {
    return (slide.status || '').toUpperCase() === 'PUBLISHED';
}

/**
 * The file a staff member sees for a document slide: the published one when
 * the slide is published, else the draft, falling back to the published file
 * (a draft can hold a null `data`) — the same rule the slide viewer applies.
 */
export function staffDocumentData(slide: LibrarySlideLike): string {
    const doc = slide.document_slide;
    if (!doc) return '';
    if (isPublished(slide)) return doc.published_data || '';
    return doc.data || doc.published_data || '';
}

/** Same rule for a video's file / link. */
export function staffVideoUrl(slide: LibrarySlideLike): string {
    const video = slide.video_slide;
    if (!video) return '';
    return (
        (isPublished(slide)
            ? video.published_url || video.url
            : video.url || video.published_url) || ''
    ).trim();
}

/** Same rule for an audio slide: its file id, or its link. */
export function staffAudioSource(
    slide: LibrarySlideLike
): { url: string; source_type: 'FILE' | 'URL' } | null {
    const audio = slide.audio_slide;
    if (!audio) return null;
    if ((audio.source_type || '').toUpperCase() === 'URL') {
        const link = (audio.external_url || '').trim();
        return link ? { url: link, source_type: 'URL' } : null;
    }
    const file = (
        (isPublished(slide)
            ? audio.published_audio_file_id || audio.audio_file_id
            : audio.audio_file_id || audio.published_audio_file_id) || ''
    ).trim();
    return file ? { url: file, source_type: 'FILE' } : null;
}

/** Rich text is stored as HTML; a legacy DOC slide may instead hold a file id. */
export function looksLikeHtml(value: string | null | undefined): boolean {
    const content = (value || '').trim();
    return (
        content.startsWith('<') || content.indexOf('<html') >= 0 || content.indexOf('<body') >= 0
    );
}

const DOC_CARD_TYPES: Record<string, LibraryItemType> = {
    CODE: 'code',
    JUPYTER: 'jupyter',
    SCRATCH: 'scratch',
    SPREADSHEET: 'spreadsheet',
    DISCUSSION: 'discussion',
    FLASHCARDS: 'activity',
    POLL: 'activity',
    GAME: 'activity',
    SIMULATION: 'activity',
    PDF: 'pdf',
    PPT_ANIM: 'deck',
    DOC: 'doc',
    HTML: 'html',
    PRESENTATION: 'presentation',
};

const SLIDE_CARD_TYPES: Record<string, LibraryItemType> = {
    ASSIGNMENT: 'assignment',
    ASSESSMENT: 'assessment',
    SCORM: 'scorm',
    VIDEO: 'video',
    HTML_VIDEO: 'ai_video',
    AUDIO: 'audio',
    QUESTION: 'question',
    QUIZ: 'quiz',
};

/** What a card stands for, from the slide types it was saved with. */
export function cardTypeOf(source: { slide_type: string; doc_type: string }): LibraryItemType {
    const slideType = (source.slide_type || '').toUpperCase();
    if (slideType === 'DOCUMENT') {
        return DOC_CARD_TYPES[(source.doc_type || '').toUpperCase()] ?? 'other';
    }
    return SLIDE_CARD_TYPES[slideType] ?? 'other';
}

/** The type shown for a placed item (a card shows the slide type it stands for). */
export function itemTypeOf(data: BoardEmbedData): LibraryItemType {
    return data.kind === 'card' ? cardTypeOf(data.source) : data.kind;
}

function filterFor(type: LibraryItemType, isCard: boolean): LibraryFilter {
    if (isCard) return 'other';
    switch (type) {
        case 'deck':
            return 'decks';
        case 'pdf':
            return 'pdfs';
        case 'video':
        case 'youtube':
        case 'ai_video':
        case 'audio':
            return 'videos';
        case 'html':
        case 'doc':
            return 'pages';
        case 'question':
        case 'quiz':
            return 'questions';
        default:
            return 'other';
    }
}

/** The board item for a slide; null only for a slide that is gone (or has no id). */
export function boardItemForSlide(
    slide: LibrarySlideLike | null | undefined,
    chapterId: string | null
): BoardLibraryItem | null {
    if (!slide || !slide.id || isGone(slide.status)) return null;
    const slideType = (slide.source_type || '').toUpperCase();
    const docType =
        slideType === 'DOCUMENT' ? (slide.document_slide?.type || '').toUpperCase() : '';
    const title = slide.title || slide.document_slide?.title || slide.video_slide?.title || '';
    const base = { slide_id: slide.id, chapter_id: chapterId, title };
    const item = (type: LibraryItemType, data: BoardEmbedData): BoardLibraryItem => ({
        slideId: base.slide_id,
        chapterId,
        title,
        kind: data.kind,
        type,
        filter: filterFor(type, data.kind === 'card'),
        data,
    });
    /** No player for it (or nothing in it yet): a card that opens the slide's own viewer. */
    const card = (type: LibraryItemType): BoardLibraryItem =>
        item(type, {
            ...base,
            kind: 'card',
            source: { slide_type: slideType, doc_type: docType },
            state: {},
        });

    if (slideType === 'DOCUMENT') {
        const data = staffDocumentData(slide).trim();
        if (docType === 'PPT_ANIM' && data) {
            return item('deck', {
                ...base,
                kind: 'deck',
                source: { base_url: data },
                state: { index: 0 },
            });
        }
        if (docType === 'PDF' && data) {
            return item('pdf', {
                ...base,
                kind: 'pdf',
                source: { file_id: data },
                state: { page: 0 },
            });
        }
        if (docType === 'HTML' && data) {
            return item('html', { ...base, kind: 'html', source: {}, state: { y: 0 } });
        }
        if (docType === 'DOC' && looksLikeHtml(data)) {
            return item('doc', { ...base, kind: 'doc', source: {}, state: { y: 0 } });
        }
        if (docType === 'PRESENTATION' && data) {
            return {
                slideId: base.slide_id,
                chapterId,
                title,
                kind: 'presentation',
                type: 'presentation',
                filter: 'other',
                data: null,
                drawingFileId: data,
            };
        }
        return card(DOC_CARD_TYPES[docType] ?? 'other');
    }

    if (slideType === 'VIDEO') {
        const video = slide.video_slide;
        const url = staffVideoUrl(slide);
        // A video beside a code editor / notebook: only its own viewer shows both.
        if ((video?.embedded_type || '').trim()) return card('split');
        if (!video || !url) return card('video');
        const resolved = resolveVideoSourceType(video);
        if (resolved === 'FILE_ID') {
            return item('video', {
                ...base,
                kind: 'video',
                source: { url, source_type: 'FILE_ID' },
                state: { t: 0 },
            });
        }
        return item('youtube', {
            ...base,
            kind: 'youtube',
            source: { url, source_type: resolved },
            state: { t: 0 },
        });
    }

    if (slideType === 'HTML_VIDEO') {
        const videoId = (slide.html_video_slide?.ai_gen_video_id || '').trim();
        if (!videoId) return card('ai_video');
        return item('ai_video', {
            ...base,
            kind: 'ai_video',
            source: { video_id: videoId },
            state: {},
        });
    }

    if (slideType === 'AUDIO') {
        const source = staffAudioSource(slide);
        if (!source) return card('audio');
        return item('audio', { ...base, kind: 'audio', source, state: { t: 0 } });
    }

    if (slideType === 'QUESTION' || slideType === 'QUIZ') {
        const kind = slideType === 'QUESTION' ? 'question' : 'quiz';
        const has = slideType === 'QUESTION' ? slide.question_slide : slide.quiz_slide;
        if (!has) return card(kind);
        return item(kind, {
            ...base,
            kind,
            source: {},
            state: { index: 0, revealed: false },
        });
    }

    return card(SLIDE_CARD_TYPES[slideType] ?? 'other');
}

/** The slides of one chapter as board items, in lecture order. */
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

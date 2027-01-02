import type {
    ContinueNextItem,
    ContinuePlace,
    ContinueRecentItem,
    ContinueTeaching,
} from '@/services/class-notes';

/**
 * Pure logic for the dashboard's "Continue teaching" card: which rows to show,
 * in what order, how each is worded, and the link that opens Teach directly.
 */

/** What Teach can present. Anything else is left off the card. */
export type ContinueKind = 'deck' | 'pdf';

export function continueKindOf(documentType: string | null | undefined): ContinueKind | null {
    if (documentType === 'PPT_ANIM') return 'deck';
    if (documentType === 'PDF') return 'pdf';
    return null;
}

export interface ContinueGroups {
    /** Started but not finished — newest first, as the server sent them. */
    resume: ContinueRecentItem[];
    /** The lecture after a batch's finished one. */
    next: ContinueNextItem[];
    /** Finished lectures, newest first. */
    taught: ContinueRecentItem[];
}

function teachable(place: ContinuePlace): boolean {
    return (
        continueKindOf(place.document_type) !== null &&
        !!place.package_session_id &&
        !!place.course_id &&
        !!place.chapter_id &&
        !!place.slide_id
    );
}

/** Splits the response into the card's three groups, dropping what Teach cannot open. */
export function groupContinueTeaching(data: ContinueTeaching | null | undefined): ContinueGroups {
    const recent = Array.isArray(data?.recent) ? data.recent.filter(teachable) : [];
    const next = Array.isArray(data?.next) ? data.next.filter(teachable) : [];
    return {
        resume: recent.filter((item) => !item.finished),
        next,
        taught: recent.filter((item) => item.finished),
    };
}

export function isContinueEmpty(groups: ContinueGroups): boolean {
    return groups.resume.length + groups.next.length + groups.taught.length === 0;
}

/** How many rows the card shows before "Show all". */
export const CONTINUE_VISIBLE_ROWS = 5;
/** Finished lectures shown before expanding. */
export const CONTINUE_TAUGHT_PREVIEW = 3;

export interface ContinuePlan {
    resume: ContinueRecentItem[];
    next: ContinueNextItem[];
    taught: ContinueRecentItem[];
    /** Rows held back until the teacher expands the card. */
    hidden: number;
}

/**
 * What is on screen. Collapsed: at most five rows in all — unfinished lectures
 * first, then "next" lectures, then up to three finished ones in what is left.
 */
export function planContinueRows(groups: ContinueGroups, expanded: boolean): ContinuePlan {
    if (expanded) return { ...groups, hidden: 0 };
    let room = CONTINUE_VISIBLE_ROWS;
    const resume = groups.resume.slice(0, room);
    room -= resume.length;
    const next = groups.next.slice(0, room);
    room -= next.length;
    const taught = groups.taught.slice(0, Math.min(room, CONTINUE_TAUGHT_PREVIEW));
    const total = groups.resume.length + groups.next.length + groups.taught.length;
    return { resume, next, taught, hidden: total - resume.length - next.length - taught.length };
}

export interface ContinueProgress {
    /** 1-based unit the class stopped on. */
    current: number;
    /** Null when the lecture's length is not known. */
    total: number | null;
    /** 0..100 for the progress bar; null without a total. */
    percent: number | null;
    /** "slide" for a deck, "page" for a PDF. */
    unit: 'slide' | 'page';
}

export function continueProgress(item: ContinueRecentItem): ContinueProgress {
    const total = item.total_slides && item.total_slides > 0 ? item.total_slides : null;
    const raw = Math.max(0, Math.floor(item.position_slide || 0)) + 1;
    const current = total ? Math.min(raw, total) : raw;
    return {
        current,
        total,
        percent: total ? Math.round((current / total) * 100) : null,
        unit: continueKindOf(item.document_type) === 'pdf' ? 'page' : 'slide',
    };
}

function named(value: string | null | undefined): string {
    const text = (value ?? '').trim();
    return text.toLowerCase() === 'default' ? '' : text;
}

/** "Course › Subject › Module › Chapter", skipping blanks and DEFAULT placeholders. */
export function continuePath(place: ContinuePlace): string {
    return [place.course_name, place.subject_name, place.module_name, place.chapter_name]
        .map(named)
        .filter(Boolean)
        .join(' › ');
}

/** The batch's own name, else "Course · Level · Session". */
export function continueBatchName(place: ContinuePlace): string {
    const own = (place.batch_name ?? '').trim();
    if (own) return own;
    return [place.course_name, place.level_name, place.session_name]
        .map(named)
        .filter(Boolean)
        .join(' · ');
}

export const TEACH_SLIDES_ROUTE =
    '/study-library/courses/course-details/subjects/modules/chapters/slides' as const;

/** The page a class started from the card returns to when it ends. */
export type TeachReturnTarget = 'dashboard' | 'lms-dashboard';

export interface TeachDeepLinkSearch {
    courseId: string;
    levelId: string;
    subjectId: string;
    moduleId: string;
    chapterId: string;
    slideId: string;
    sessionId: string;
    /** The batch (package session) to teach: the slides page starts Teach for it at once. */
    teach: string;
    /** Where to go back to when the class ends. */
    teachFrom: TeachReturnTarget;
}

/**
 * Search params that open the slides page on this lecture and start Teach for
 * this batch straight away. Null when the lecture cannot be opened that way.
 */
export function teachDeepLink(
    place: ContinuePlace,
    returnTo: TeachReturnTarget = 'dashboard'
): TeachDeepLinkSearch | null {
    if (!teachable(place)) return null;
    return {
        courseId: place.course_id || '',
        levelId: place.level_id || '',
        subjectId: place.subject_id || '',
        moduleId: place.module_id || '',
        chapterId: place.chapter_id || '',
        slideId: place.slide_id || '',
        sessionId: place.session_id || '',
        teach: place.package_session_id || '',
        teachFrom: returnTo,
    };
}

/** A stable key for a row (one per batch + lecture). */
export function continueRowKey(place: ContinuePlace): string {
    return `${place.package_session_id}:${place.slide_id}`;
}

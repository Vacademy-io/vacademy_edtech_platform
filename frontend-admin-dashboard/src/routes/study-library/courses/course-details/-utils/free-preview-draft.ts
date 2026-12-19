import type { FreePreviewChanges, FreePreviewChoice, FreePreviewMark } from '../-services/free-preview';

/** The free lessons being edited: lesson id → its limit, or null for the whole lesson. */
export type FreePreviewDraft = Record<string, number | null>;

const LONG_VIDEO_MINUTES = 15;
const LONG_PDF_PAGES = 15;
const DEFAULT_LIMIT = 10;

/** A long lecture or PDF starts at its first 10 minutes or pages; a short one is open in full. */
export const defaultLimit = (choice: FreePreviewChoice): number | null => {
    if (choice.kind === 'VIDEO' && (choice.duration_millis ?? 0) > LONG_VIDEO_MINUTES * 60_000) return DEFAULT_LIMIT;
    if (choice.kind === 'PDF' && (choice.total_pages ?? 0) > LONG_PDF_PAGES) return DEFAULT_LIMIT;
    return null;
};

export const marksToDraft = (marks: FreePreviewMark[]): FreePreviewDraft =>
    Object.fromEntries(marks.map((m) => [m.slide_id, m.limit_value ?? null]));

/** Only what differs from the saved marks, so two admins do not undo each other. */
export const changesOf = (saved: FreePreviewMark[], draft: FreePreviewDraft): FreePreviewChanges => {
    const before = marksToDraft(saved);
    return {
        set: Object.entries(draft)
            .filter(([id, limit]) => !(id in before) || before[id] !== limit)
            .map(([slide_id, limit_value]) => ({ slide_id, limit_value })),
        remove: Object.keys(before).filter((id) => !(id in draft)),
    };
};

const isDefault = (name?: string | null) => !name || name.trim().toLowerCase() === 'default';

export interface FreePreviewChapter {
    id: string;
    /** "Subject › Module › Chapter" without the placeholder levels; "" when all are placeholders. */
    name: string;
    lessons: FreePreviewChoice[];
}

export const groupByChapter = (choices: FreePreviewChoice[]): FreePreviewChapter[] => {
    const groups = new Map<string, FreePreviewChapter>();
    choices.forEach((c) => {
        let group = groups.get(c.chapter_id);
        if (!group) {
            const name = [c.subject_name, c.module_name, c.chapter_name].filter((n) => !isDefault(n)).join(' › ');
            group = { id: c.chapter_id, name, lessons: [] };
            groups.set(c.chapter_id, group);
        }
        group.lessons.push(c);
    });
    return [...groups.values()];
};

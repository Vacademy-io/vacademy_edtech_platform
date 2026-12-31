import type { StatusTone } from '@/components/design-system/status-chips';
import type { TFunction } from 'i18next';
import { AITaskIndividualListInterface } from '@/types/ai/generate-assessment/generate-complete-assessment';
import { formatDate } from '@/lib/formatters';

export type FileFamily = 'pdf' | 'audio' | 'image' | 'doc' | 'none';

export const stripExtension = (name: string): string => {
    const i = name.lastIndexOf('.');
    return i > 0 ? name.slice(0, i) : name;
};

export const classifyFile = (mime: string | undefined): FileFamily => {
    if (!mime) return 'none';
    const m = mime.toLowerCase();
    if (m.includes('pdf')) return 'pdf';
    if (
        m.startsWith('audio') ||
        m.includes('mp3') ||
        m.includes('wav') ||
        m.includes('flac') ||
        m.includes('aac') ||
        m.includes('m4a') ||
        m.includes('mpeg')
    )
        return 'audio';
    if (m.startsWith('image')) return 'image';
    if (
        m.includes('word') ||
        m.includes('document') ||
        m.includes('presentation') ||
        m.includes('ppt')
    )
        return 'doc';
    return 'doc';
};

// Namespace: aiCenterFormat. Called `buildXxx(t)` (rather than a fixed
// Record) since the labels must be resolved against the caller's active
// language — see the `buildStatusFilters`/`buildSourceFilters` precedent in
// AITasksList.tsx / RecentWorkDialog.tsx.
export const buildSourceLabel = (t: TFunction): Record<FileFamily, string> => ({
    pdf: t('source.pdf'),
    audio: t('source.audio'),
    image: t('source.image'),
    doc: t('source.doc'),
    none: t('source.none'),
});

export const routeForFamily: Record<FileFamily, string> = {
    pdf: '/ai-center/ai-tools/vsmart-upload',
    audio: '/ai-center/ai-tools/vsmart-audio',
    image: '/ai-center/ai-tools/vsmart-image',
    doc: '/ai-center/ai-tools/vsmart-upload',
    none: '/ai-center/ai-tools/vsmart-prompt',
};

// The server stores the human title inside the generated `result_json` payload
// (e.g. "Respiration in Organisms - Class 10"), not on the task row itself. Prefer
// it over the auto-generated `Task_<timestamp>` name when present.
const titleFromResultJson = (raw: unknown): string | null => {
    if (typeof raw !== 'string' || !raw) return null;
    try {
        const parsed = JSON.parse(raw) as { title?: unknown };
        if (typeof parsed.title === 'string') {
            const trimmed = parsed.title.trim();
            if (trimmed) return trimmed;
        }
    } catch {
        // result_json may be empty, partial, or non-JSON for in-progress/failed tasks
    }
    return null;
};

// `fallback`, when provided by the caller, wins over the translated default
// (callers pass their own contextual fallback, e.g. a source label or a
// tool-specific placeholder — see RecentWorkDialog.tsx / RecentFilesPanel.tsx).
export const taskDisplayName = (
    task: AITaskIndividualListInterface,
    t: TFunction,
    fallback?: string
): string => {
    const generatedTitle = titleFromResultJson(task.result_json);
    if (generatedTitle) return generatedTitle;
    if (task.file_detail?.file_name) return stripExtension(task.file_detail.file_name);
    if (task.task_name && !/^Task_\d/.test(task.task_name)) return task.task_name;
    return fallback ?? t('taskDisplayName.untitledDraft');
};

export const relativeTime = (iso: string, t: TFunction): string => {
    const time = new Date(iso).getTime();
    if (Number.isNaN(time)) return '';
    const diff = Math.round((Date.now() - time) / 1000);
    if (diff < 60) return t('relativeTime.justNow');
    if (diff < 3600) return t('relativeTime.minutesAgo', { count: Math.floor(diff / 60) });
    if (diff < 86400) return t('relativeTime.hoursAgo', { count: Math.floor(diff / 3600) });
    if (diff < 7 * 86400) return t('relativeTime.daysAgo', { count: Math.floor(diff / 86400) });
    return formatDate(iso);
};

export const statusTone = (status: string): StatusTone => {
    if (status === 'COMPLETED') return 'success';
    if (status === 'FAILED') return 'danger';
    return 'info';
};

// The default branch reformats whatever raw enum value the backend sent
// (e.g. a status this catalog doesn't know about yet) rather than translating
// it, since there's no fixed key to look up.
export const statusLabel = (status: string, t: TFunction): string => {
    if (status === 'COMPLETED') return t('status.completed');
    if (status === 'FAILED') return t('status.failed');
    if (status === 'PROGRESS') return t('status.inProgress');
    return status.charAt(0) + status.slice(1).toLowerCase();
};

/** The ten AI tools, named after their address (/ai-center/ai-tools/vsmart-<tool>). Never shown. */
export type AiTool =
    | 'upload'
    | 'extract'
    | 'image'
    | 'audio'
    | 'prompt'
    | 'chat'
    | 'organizer'
    | 'sorter'
    | 'lecture'
    | 'feedback';

/** The AiTaskType the server keeps each tool's work under. */
export const TASK_TYPE_BY_TOOL: Record<AiTool, string> = {
    upload: 'PDF_TO_QUESTIONS',
    extract: 'PDF_TO_QUESTIONS',
    image: 'IMAGE_TO_QUESTIONS',
    audio: 'AUDIO_TO_QUESTIONS',
    prompt: 'TEXT_TO_QUESTIONS',
    chat: 'CHAT_WITH_PDF',
    organizer: 'PDF_TO_QUESTIONS_WITH_TOPIC',
    sorter: 'SORT_QUESTIONS_TOPIC_WISE',
    lecture: 'LECTURE_PLANNER',
    feedback: 'LECTURE_FEEDBACK',
};

/** Title of the list of a tool's earlier work, such as "Your recordings". */
export const taskListTitle = (tool: AiTool, t: TFunction): string => t(`taskListTitle.${tool}`);

// The task's AiTaskType. `input_type` is NOT it — that field only ever holds
// PROMPT_ID/PDF_ID/IMAGE_ID/AUDIO_ID, which a topic-question task and a lecture
// plan share — so anything keyed off the tool must read `type`.
export const taskType = (task: AITaskIndividualListInterface): string => task.type ?? '';

// Task types that produce questions viewable via AIQuestionsPreview.
// Chat, lecture-plan, and lecture-review tasks use their own preview components.
export const QUESTION_TASK_TYPES = new Set<string>([
    'PDF_TO_QUESTIONS',
    'PDF_TO_QUESTIONS_WITH_TOPIC',
    'IMAGE_TO_QUESTIONS',
    'AUDIO_TO_QUESTIONS',
    'TEXT_TO_QUESTIONS',
]);

export const isQuestionTask = (task: AITaskIndividualListInterface): boolean =>
    QUESTION_TASK_TYPES.has(taskType(task));

// Task types worth surfacing in the aggregated history. The task table also
// carries background rows (translation, KB ingestion, per-turn chat) that are
// not a piece of work the user can reopen from here.
const HISTORY_TASK_TYPES = new Set<string>([
    ...QUESTION_TASK_TYPES,
    'SORT_QUESTIONS_TOPIC_WISE',
    'LECTURE_PLANNER',
    'LECTURE_FEEDBACK',
    'KB_PAPER_GENERATE',
]);

// Rows from before ai_service started sending `type` have no type at all; they
// stay listed (they were listed before) rather than silently vanishing.
export const isHistoryTask = (task: AITaskIndividualListInterface): boolean =>
    !task.type || HISTORY_TASK_TYPES.has(task.type);

// Where a task that can't be previewed inline should send the user. Keyed by
// task type first (the tool that made it); the file family is only a fallback
// for rows with no type.
const ROUTE_BY_TASK_TYPE: Record<string, string> = {
    TEXT_TO_QUESTIONS: '/ai-center/ai-tools/vsmart-prompt',
    PDF_TO_QUESTIONS: '/ai-center/ai-tools/vsmart-upload',
    PDF_TO_QUESTIONS_WITH_TOPIC: '/ai-center/ai-tools/vsmart-organizer',
    IMAGE_TO_QUESTIONS: '/ai-center/ai-tools/vsmart-image',
    AUDIO_TO_QUESTIONS: '/ai-center/ai-tools/vsmart-audio',
    SORT_QUESTIONS_TOPIC_WISE: '/ai-center/ai-tools/vsmart-sorter',
    LECTURE_PLANNER: '/ai-center/ai-tools/vsmart-lecture',
    LECTURE_FEEDBACK: '/ai-center/ai-tools/vsmart-feedback',
    CHAT_WITH_PDF: '/ai-center/ai-tools/vsmart-chat',
};

export const routeForTask = (task: AITaskIndividualListInterface): string =>
    ROUTE_BY_TASK_TYPE[taskType(task)] ?? routeForFamily[classifyFile(task.file_detail?.file_type)];

export interface ReportBrandingSettings {
    primary_color: string;
    secondary_color: string;
    show_letterhead: boolean;
    letterhead_file_id: string | null;
    show_logo_in_header: boolean;
    logo_file_id: string | null;
    show_watermark: boolean;
    watermark_text: string;
    watermark_opacity: number;
    footer_text: string;
    header_html: string;
    footer_html: string;
}

/**
 * Role-wise control over who receives assessment result / evaluation
 * notifications (result-release + re-evaluation emails, and learner reports).
 * `roles` maps a role key (uppercased: ADMIN / TEACHER / STUDENT / LEARNER /
 * EVALUATOR / a custom role name) to whether that role receives the notification.
 * A role absent from the map falls back to the default: STUDENT/LEARNER = on,
 * every other role (incl. ADMIN) = off.
 */
export interface ResultNotificationSettings {
    version: number;
    roles: Record<string, boolean>;
    /**
     * The learners' parents (father, mother, guardian) get the result through the parent
     * templates. Absent = on; stored only when turned off. Independent of the learner role.
     */
    parents?: boolean;
}

/**
 * Role-wise control over who on the staff hears about a learner's request from inside a test
 * (a problem with a question, more time, another attempt), and on which channels. `roles` maps
 * a role key (ADMIN / TEACHER / a custom role name) to on/off; a role absent from the map falls
 * back to the default: ADMIN on, every other role off. Learner roles are never notified.
 * `channels.inApp` = dashboard bell + app push; `channels.email` = an email. Both default on.
 */
export interface LearnerRequestNotificationSettings {
    version: number;
    roles: Record<string, boolean>;
    channels: { inApp: boolean; email: boolean };
}

/** Default: only ADMIN hears about learner requests. */
export const defaultReceivesLearnerRequestNotification = (roleKey: string): boolean =>
    (roleKey || '').toUpperCase() === 'ADMIN';

/**
 * Calculator offered inside the live test.
 * - `basic`     — four-function keypad (arithmetic only).
 * - `scientific` — JEE/NEET-style: trig and inverse trig, log/ln, powers and
 *   roots, factorial, π/e and a DEG/RAD toggle. Still a plain on-screen
 *   calculator — no programmability, no stored formulas.
 */
export type ExamCalculatorMode = 'basic' | 'scientific';

/**
 * How the live-test surface behaves for learners. Read by the learner app
 * (frontend-learner-dashboard-app) when it renders the exam shell, so an
 * institute can turn exam tools on/off without a release.
 */
export interface ExamExperienceSettings {
    calculator: {
        enabled: boolean;
        mode: ExamCalculatorMode;
    };
    scratchpad: {
        enabled: boolean;
    };
    questionPalette: {
        enabled: boolean;
        defaultView: 'grid' | 'list';
    };
    /** Marks / negative-marks chips on each question. */
    showMarkingScheme: boolean;
    mobile: {
        /**
         * Hide app chrome (chatbot launcher, floating helpers) while a learner is
         * inside a live test on a phone, leaving only the assessment safe zone.
         */
        hideAppNavigation: boolean;
    };
}

/**
 * AI copy checking template: INSIDE = the teacher's remarks written on the
 * copy (the usual checked copy); OUTSIDE = marks on the copy, remarks in a
 * "Teacher comments" panel beside it.
 */
export type CommentPlacement = 'INSIDE' | 'OUTSIDE';

/**
 * What happens to uploaded copies in a bulk AI check (web and Evalezy): ASK = the
 * teacher chooses each time (the default); MAP = always matched to the
 * assessment's students; CHECK_ONLY = only checked and returned as a zip, never
 * matched to a student or shown as a submission.
 */
export type StudentMapping = 'ASK' | 'MAP' | 'CHECK_ONLY';

/**
 * The language the AI writes its remarks in: AUTO gives a Hindi or Sanskrit copy
 * Hindi remarks (every other copy English); ENGLISH keeps every copy in English.
 */
export type RemarksLanguage = 'AUTO' | 'ENGLISH';

/**
 * Spelling and grammar on AI-checked copies: HIGHLIGHT = each error underlined
 * with its correction and listed in the answer's feedback, no marks deducted.
 */
export type LanguageFeedback = 'HIGHLIGHT' | 'OFF';

/** Ink, darkness, handwriting and size of the AI's pen on checked copies (ai_service pen_style.py). */
export type PenInkName = 'RED' | 'BLUE' | 'GREEN' | 'BLACK' | 'PURPLE';
/** A named ink, or a "#rrggbb" the teacher picked. */
export type PenInk = PenInkName | `#${string}`;
export type PenFont =
    | 'DAWNING_OF_A_NEW_DAY'
    | 'COVERED_BY_YOUR_GRACE'
    | 'OVER_THE_RAINBOW'
    | 'CAVEAT'
    | 'CEDARVILLE_CURSIVE'
    | 'KALAM'
    | 'PATRICK_HAND'
    | 'ARCHITECTS_DAUGHTER';
export type PenSize = 'SMALL' | 'MEDIUM' | 'LARGE';
export interface PenStyle {
    ink: PenInk;
    font: PenFont;
    size: PenSize;
    /** 0 lightest .. 100 darkest; 50 leaves the ink as it is. */
    darkness: number;
}
export const DEFAULT_PEN_STYLE: PenStyle = {
    ink: 'RED',
    font: 'KALAM',
    size: 'MEDIUM',
    darkness: 50,
};

export interface AiCopyCheckSettings {
    /** The template preselected when copies are sent for AI checking. */
    commentPlacement: CommentPlacement;
    /** The pen every checked copy is drawn with. Absent = the usual red pen. */
    penStyle?: PenStyle;
    /** Whether uploaded copies are matched to students. Absent = ASK. */
    studentMapping?: StudentMapping;
    /** The language of the AI's remarks. Absent = AUTO. */
    remarksLanguage?: RemarksLanguage;
}

/** How the AI checks one assessment's copies, kept on the assessment (snake_case, as sent). */
export interface CopyCheckConfig {
    subject?: string | null;
    level?: string | null;
    instructions?: string | null;
    language_feedback?: LanguageFeedback | null;
    /** The examination board ("CBSE", "ICSE", a state board): picks how remarks are worded. */
    board?: string | null;
    /** The institute's own remark wording; beats the board's. */
    comment_guidelines?: string | null;
}

/**
 * Assessment folders: group assessments (e.g. an "English" folder) on the admin list
 * and show them to learners as folder cards. Off = the flat list, as before.
 * Read by the learner app too, so keep the shape in sync there.
 */
export interface AssessmentFolderSettings {
    enabled: boolean;
}

/** Size of a scanned page in Evalezy: STANDARD keeps uploads light, HIGH helps small handwriting. */
export type EvalezyScanQuality = 'STANDARD' | 'HIGH';

/**
 * Evalezy — the simple copy-check app (evalezy.vacademy.io and the Evalezy mobile
 * app): pick an assessment, scan or upload copies, the AI checks them, download
 * the checked copies as a zip. Same portal and login; these switches are the
 * institute's whole control over it. The AI template, instructions and language
 * feedback come from `aiCopyCheck` like every other copy check.
 */
export interface EvalezySettings {
    /** This institute's admins may use Evalezy. Off = the app shows a "turned off" page. */
    enabled: boolean;
    /** Scan pages with the device camera. */
    allowCamera: boolean;
    /** Pick PDFs and photos from the device. */
    allowUpload: boolean;
    scanQuality: EvalezyScanQuality;
    /** Email the person who sent the copies when the batch is checked. */
    notifyEmail: boolean;
}

/**
 * One performance remark: a student whose percentage of the marks is between `fromPercent` and
 * `toPercent` (both ends included) gets `remark` on their report and in the results CSV. Where two
 * ranges share an end (50–80, 80–100) the range that starts higher wins; a percentage in no range
 * gets no remark. A blank number is kept while the admin types, and skipped by the backend.
 */
export interface PerformanceRemarkBand {
    fromPercent: number | null;
    toPercent: number | null;
    remark: string;
}

/**
 * The institute's performance remarks, read by assessment_service for the student report's
 * PERFORMANCE card and the results CSV's Remark column. No ranges (the default) = the report keeps
 * its percentile label and the CSV has no Remark column.
 */
export interface PerformanceRemarksSettings {
    bands: PerformanceRemarkBand[];
}

export const MAX_PERFORMANCE_REMARK_BANDS = 20;
export const MAX_PERFORMANCE_REMARK_LENGTH = 50;
/** Ranges this close (60–79 and 80–100) touch: the gap between them takes the lower range's remark. */
export const PERFORMANCE_REMARK_TOUCHING_GAP = 1;

const remarkPercent = (value: unknown): number | null => {
    if (typeof value === 'number' && Number.isFinite(value)) return value;
    if (typeof value === 'string' && value.trim() !== '' && Number.isFinite(Number(value))) {
        return Number(value);
    }
    return null;
};

/** The saved ranges, or none for anything missing or malformed. */
export const normalizePerformanceRemarks = (
    incoming?: Partial<PerformanceRemarksSettings> | null
): PerformanceRemarksSettings => {
    const saved: unknown = incoming?.bands;
    const list: unknown[] = Array.isArray(saved) ? saved : [];
    return {
        bands: list
            .filter((band): band is Record<string, unknown> => !!band && typeof band === 'object')
            .slice(0, MAX_PERFORMANCE_REMARK_BANDS)
            .map((band) => ({
                fromPercent: remarkPercent(band.fromPercent),
                toPercent: remarkPercent(band.toPercent),
                remark: typeof band.remark === 'string' ? band.remark : '',
            })),
    };
};

/** Why a range will be skipped, or null when it is complete. */
export type PerformanceRemarkBandProblem =
    | 'missingNumber'
    | 'outOfRange'
    | 'fromAboveTo'
    | 'missingRemark';

export const performanceRemarkBandProblem = (
    band: PerformanceRemarkBand
): PerformanceRemarkBandProblem | null => {
    if (band.fromPercent === null || band.toPercent === null) return 'missingNumber';
    const inRange = (n: number) => n >= 0 && n <= 100;
    if (!inRange(band.fromPercent) || !inRange(band.toPercent)) return 'outOfRange';
    if (band.fromPercent > band.toPercent) return 'fromAboveTo';
    if (!band.remark.trim()) return 'missingRemark';
    return null;
};

/**
 * The percentages (0–100) that no complete range covers, as [from, to] pairs, so the card can
 * say who will get no remark. Ranges whose gap is at most PERFORMANCE_REMARK_TOUCHING_GAP count
 * as touching, the same rule the backend applies. Empty when there are no complete ranges.
 */
export const uncoveredPerformanceRanges = (
    bands: PerformanceRemarkBand[]
): Array<[number, number]> => {
    const complete = bands
        .filter((band) => performanceRemarkBandProblem(band) === null)
        .map((band) => [band.fromPercent as number, band.toPercent as number] as [number, number])
        .sort((a, b) => a[0] - b[0]);
    const first = complete[0];
    if (!first) return [];
    const gaps: Array<[number, number]> = [];
    if (first[0] > 0) gaps.push([0, first[0]]);
    let reach = first[1];
    for (const [from, to] of complete.slice(1)) {
        if (from - reach > PERFORMANCE_REMARK_TOUCHING_GAP) gaps.push([reach, from]);
        reach = Math.max(reach, to);
    }
    if (reach < 100) gaps.push([reach, 100]);
    return gaps;
};

/**
 * The institute's default for the AI report that is made for every student after they submit.
 * A test's own switch (Step 1 > Student report, report_options.ai_report) wins; a test that never
 * chose follows this. Read by assessment_service at submit time. Absent = on, as before.
 */
export interface AiReportSettings {
    defaultEnabled: boolean;
}

/** The saved default; on for anything missing, off only when it was explicitly switched off. */
export const normalizeAiReportSettings = (
    incoming?: Partial<AiReportSettings> | null
): AiReportSettings => ({ defaultEnabled: incoming?.defaultEnabled !== false });

export interface AssessmentSettingsData {
    offlineEntry: {
        enabled: boolean;
    };
    /** Whether a student's AI report is made on its own after they submit, unless the test says otherwise. */
    aiReport?: AiReportSettings;
    /** Remarks by percentage for the student report and the results CSV. */
    performanceRemarks?: PerformanceRemarksSettings;
    assessmentFolders?: AssessmentFolderSettings;
    /** Folders on the Question Banks and Papers page; off unless enabled === true. */
    questionPaperFolders?: AssessmentFolderSettings;
    reportBranding: ReportBrandingSettings;
    resultNotifications: ResultNotificationSettings;
    learnerRequestNotifications?: LearnerRequestNotificationSettings;
    examExperience: ExamExperienceSettings;
    aiCopyCheck?: AiCopyCheckSettings;
    evalezy?: EvalezySettings;
}

/** Default: STUDENT/LEARNER receive results; every other role (incl. ADMIN) does not. */
export const defaultReceivesResultNotification = (roleKey: string): boolean => {
    const key = (roleKey || '').toUpperCase();
    return key === 'STUDENT' || key === 'LEARNER';
};

export interface AssessmentSettingsRequest {
    setting_name: string;
    setting_data: AssessmentSettingsData;
}

export interface AssessmentSettingsResponse {
    data: AssessmentSettingsData;
}

export const DEFAULT_REPORT_BRANDING: ReportBrandingSettings = {
    primary_color: '#FF6B35',
    secondary_color: '#6C5CE7',
    show_letterhead: false,
    letterhead_file_id: null,
    show_logo_in_header: true,
    logo_file_id: null,
    show_watermark: false,
    watermark_text: '',
    watermark_opacity: 0.05,
    footer_text:
        'This report is auto-generated. For queries, contact your institute administrator.',
    header_html: '',
    footer_html: '',
};

/**
 * Defaults match the behaviour learners already had before these toggles
 * existed, except the calculator — which is off until an institute opts in,
 * because a calculator in a no-calculator exam is a fairness problem.
 */
export const DEFAULT_EXAM_EXPERIENCE: ExamExperienceSettings = {
    calculator: { enabled: false, mode: 'scientific' },
    scratchpad: { enabled: false },
    questionPalette: { enabled: true, defaultView: 'grid' },
    showMarkingScheme: true,
    mobile: { hideAppNavigation: true },
};

/** On by default: Evalezy only reaches features an admin already has in the portal. */
export const DEFAULT_EVALEZY_SETTINGS: EvalezySettings = {
    enabled: true,
    allowCamera: true,
    allowUpload: true,
    scanQuality: 'STANDARD',
    notifyEmail: true,
};

/** Fill in a partially-saved `evalezy` block; unknown values fall back to the default. */
export const mergeEvalezySettings = (
    incoming?: Partial<EvalezySettings> | null
): EvalezySettings => {
    const flag = (value: unknown, fallback: boolean) =>
        typeof value === 'boolean' ? value : fallback;
    return {
        enabled: flag(incoming?.enabled, DEFAULT_EVALEZY_SETTINGS.enabled),
        allowCamera: flag(incoming?.allowCamera, DEFAULT_EVALEZY_SETTINGS.allowCamera),
        allowUpload: flag(incoming?.allowUpload, DEFAULT_EVALEZY_SETTINGS.allowUpload),
        scanQuality: incoming?.scanQuality === 'HIGH' ? 'HIGH' : 'STANDARD',
        notifyEmail: flag(incoming?.notifyEmail, DEFAULT_EVALEZY_SETTINGS.notifyEmail),
    };
};

export const DEFAULT_ASSESSMENT_SETTINGS: AssessmentSettingsData = {
    offlineEntry: {
        enabled: false,
    },
    reportBranding: { ...DEFAULT_REPORT_BRANDING },
    // Empty map => backend applies per-role defaults (STUDENT on, everything else off).
    resultNotifications: { version: 1, roles: {} },
    // Empty map => backend default (ADMIN on); both channels on.
    learnerRequestNotifications: { version: 1, roles: {}, channels: { inApp: true, email: true } },
    examExperience: {
        ...DEFAULT_EXAM_EXPERIENCE,
        calculator: { ...DEFAULT_EXAM_EXPERIENCE.calculator },
        scratchpad: { ...DEFAULT_EXAM_EXPERIENCE.scratchpad },
        questionPalette: { ...DEFAULT_EXAM_EXPERIENCE.questionPalette },
        mobile: { ...DEFAULT_EXAM_EXPERIENCE.mobile },
    },
    aiCopyCheck: { commentPlacement: 'INSIDE' },
    assessmentFolders: { enabled: false },
    questionPaperFolders: { enabled: false },
    evalezy: { ...DEFAULT_EVALEZY_SETTINGS },
    performanceRemarks: { bands: [] },
    aiReport: { defaultEnabled: true },
};

/** The saved choice, or ASK for anything missing or unknown. */
export const normalizeStudentMapping = (value: unknown): StudentMapping =>
    value === 'MAP' || value === 'CHECK_ONLY' ? value : 'ASK';

/** The saved choice, or AUTO for anything missing or unknown. */
export const normalizeRemarksLanguage = (value: unknown): RemarksLanguage =>
    value === 'ENGLISH' ? 'ENGLISH' : 'AUTO';

/** The saved template, or INSIDE for anything missing or unknown. */
export const normalizeCommentPlacement = (value: unknown): CommentPlacement =>
    value === 'OUTSIDE' ? 'OUTSIDE' : 'INSIDE';

/** Fill in any missing branch of a partially-saved `examExperience` object. */
export const mergeExamExperience = (
    incoming?: Partial<ExamExperienceSettings> | null
): ExamExperienceSettings => ({
    calculator: {
        ...DEFAULT_EXAM_EXPERIENCE.calculator,
        ...incoming?.calculator,
    },
    scratchpad: {
        ...DEFAULT_EXAM_EXPERIENCE.scratchpad,
        ...incoming?.scratchpad,
    },
    questionPalette: {
        ...DEFAULT_EXAM_EXPERIENCE.questionPalette,
        ...incoming?.questionPalette,
    },
    showMarkingScheme: incoming?.showMarkingScheme ?? DEFAULT_EXAM_EXPERIENCE.showMarkingScheme,
    mobile: {
        ...DEFAULT_EXAM_EXPERIENCE.mobile,
        ...incoming?.mobile,
    },
});

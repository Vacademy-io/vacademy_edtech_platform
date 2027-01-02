/**
 * Per-assessment report options (assessment_service V69, column `report_options`):
 * what a student's report shows about each question. Applies to every report the
 * student gets — the downloaded PDF (learner and admin download the same file),
 * the AI report, the release email attachment and the learner app's answer review.
 *
 * Wire: {"show_question_wise":bool,"show_your_answer":bool,"show_correct_answer":bool,
 * "show_explanation":bool, "student_fields":["Student Roll Number", ...]}, or null = follow
 * the institute's default report profile.
 *
 * `solutions_after_end` keeps every per-question item (questions, answers, explanations) out of
 * the reports until the exam's end time; after it the switches above apply on their own. Like
 * `student_fields` it is this assessment's own and can be sent without the four switches.
 *
 * `ai_report` is this assessment's own choice about the AI report that is made for every student
 * after they submit. Absent = the test has not chosen and the institute's default applies
 * (Settings > Assessment, on when it has none), so the Step 1 form sends it only when the choice
 * differs from that default. An admin can still make one from the submissions screen. Like
 * `student_fields` it can be sent without the four switches.
 *
 * `student_fields` are registration answers printed under the student's name. They belong to
 * this assessment only (never the institute default). Sent without the four switches when the
 * switches follow the institute default.
 */
export interface ReportOptionsForm {
    /** true = save null, so the institute default applies. */
    useInstituteDefault: boolean;
    showQuestionWise: boolean;
    showYourAnswer: boolean;
    showCorrectAnswer: boolean;
    showExplanation: boolean;
    /** Hide the question-wise items until the exam ends (this assessment only). */
    solutionsAfterEnd: boolean;
    /** Make an AI report for every student after they submit. Starts as the institute's default. */
    aiReport: boolean;
    /** The institute default this form was opened with: `aiReport` is saved only when it differs. */
    aiReportDefault: boolean;
    /** Registration field names printed under the student's name, for this assessment only. */
    studentFields: string[];
}

export type ReportOptionsWire = {
    show_question_wise?: boolean;
    show_your_answer?: boolean;
    show_correct_answer?: boolean;
    show_explanation?: boolean;
    student_fields?: string[];
    solutions_after_end?: boolean;
    ai_report?: boolean;
};

/** Most fields a report can print (the backend refuses more). */
export const MAX_REPORT_STUDENT_FIELDS = 20;

const FLAG_KEYS = [
    'show_question_wise',
    'show_your_answer',
    'show_correct_answer',
    'show_explanation',
] as const;

/** Trimmed, blanks and repeats (ignoring case) dropped, order kept, capped. */
export const cleanStudentFields = (fields: unknown): string[] => {
    if (!Array.isArray(fields)) return [];
    const seen = new Set<string>();
    const out: string[] = [];
    for (const f of fields) {
        if (typeof f !== 'string') continue;
        const name = f.trim();
        if (!name || name.length > 120 || seen.has(name.toLowerCase())) continue;
        seen.add(name.toLowerCase());
        out.push(name);
    }
    return out.slice(0, MAX_REPORT_STUDENT_FIELDS);
};

export const DEFAULT_REPORT_OPTIONS_FORM: ReportOptionsForm = {
    useInstituteDefault: true,
    showQuestionWise: true,
    showYourAnswer: true,
    showCorrectAnswer: true,
    showExplanation: true,
    solutionsAfterEnd: false,
    aiReport: true,
    aiReportDefault: true,
    studentFields: [],
};

const flag = (value: unknown) => value !== false;

/**
 * saved_data.report_options -> form. Null/garbage = institute default. Only student_fields,
 * solutions_after_end and/or ai_report (none of the four switches) = institute default switches plus those.
 * `aiReportDefault` is the institute's AI report default: a test that never chose starts on it.
 */
export const reportOptionsFormFromWire = (
    wire: unknown,
    aiReportDefault = true
): ReportOptionsForm => {
    if (!wire || typeof wire !== 'object' || Array.isArray(wire)) {
        return { ...DEFAULT_REPORT_OPTIONS_FORM, aiReport: aiReportDefault, aiReportDefault, studentFields: [] };
    }
    const w = wire as Record<string, unknown>;
    const studentFields = cleanStudentFields(w.student_fields);
    const solutionsAfterEnd = w.solutions_after_end === true;
    const aiReport = typeof w.ai_report === 'boolean' ? w.ai_report : aiReportDefault;
    const ownOnly = 'student_fields' in w || 'solutions_after_end' in w || 'ai_report' in w;
    if (!FLAG_KEYS.some((key) => key in w) && ownOnly) {
        return {
            ...DEFAULT_REPORT_OPTIONS_FORM,
            solutionsAfterEnd,
            aiReport,
            aiReportDefault,
            studentFields,
        };
    }
    return {
        useInstituteDefault: false,
        showQuestionWise: flag(w.show_question_wise),
        showYourAnswer: flag(w.show_your_answer),
        showCorrectAnswer: flag(w.show_correct_answer),
        showExplanation: flag(w.show_explanation),
        solutionsAfterEnd,
        aiReport,
        aiReportDefault,
        studentFields,
    };
};

/**
 * Form -> `report_options` for the Step 1 save. Always a value (never undefined):
 * the backend keeps the stored options when the key is absent, so null is how
 * "Institute default" with no student fields and no solutions hold clears them.
 */
export const reportOptionsWireFromForm = (
    form: ReportOptionsForm | undefined
): ReportOptionsWire | null => {
    if (!form) return null;
    const studentFields = cleanStudentFields(form.studentFields);
    const own: ReportOptionsWire = {
        ...(studentFields.length ? { student_fields: studentFields } : {}),
        ...(form.solutionsAfterEnd ? { solutions_after_end: true } : {}),
        // Stored only when it differs from the institute default the form was opened with, so a test
        // that never touched it saves exactly what it did before and keeps following the default.
        ...(form.aiReport !== (form.aiReportDefault !== false) ? { ai_report: form.aiReport } : {}),
    };
    if (form.useInstituteDefault) return Object.keys(own).length ? own : null;
    return {
        show_question_wise: form.showQuestionWise,
        show_your_answer: form.showYourAnswer,
        show_correct_answer: form.showCorrectAnswer,
        show_explanation: form.showExplanation,
        ...own,
    };
};

const normFieldName = (name: string) => name.toLowerCase().replace(/[^\p{L}\p{N}]/gu, '');

/** Same field, ignoring case, spaces and punctuation — the backend matches answers the same way. */
export const sameStudentField = (a: string, b: string) => normFieldName(a) === normFieldName(b);

// Already printed in the report header, so not offered.
const ALWAYS_SHOWN = new Set(['name', 'fullname', 'studentname', 'email', 'emailid', 'emailaddress']);

export interface ReportStudentFieldChoice {
    name: string;
    /** false = this test's registration form does not ask it (only known once the form is saved). */
    onForm: boolean | null;
}

/**
 * What the Step 1 picker offers: this test's registration form fields first (form order), then
 * the institute's own fields, then anything already saved that is in neither list. Name and
 * email are left out because every report prints them already.
 */
export const reportStudentFieldChoices = ({
    formFields,
    instituteFields,
    selected,
}: {
    formFields: string[];
    instituteFields: string[];
    selected: string[];
}): ReportStudentFieldChoice[] => {
    const formKnown = formFields.length > 0;
    const out: ReportStudentFieldChoice[] = [];
    const seen = new Set<string>();
    const add = (raw: string | null | undefined, onForm: boolean | null) => {
        const name = (raw ?? '').trim();
        const key = normFieldName(name);
        if (!key || seen.has(key) || ALWAYS_SHOWN.has(key)) return;
        seen.add(key);
        out.push({ name, onForm });
    };
    formFields.forEach((name) => add(name, true));
    instituteFields.forEach((name) => add(name, formKnown ? false : null));
    selected.forEach((name) => add(name, formKnown ? false : null));
    return out;
};

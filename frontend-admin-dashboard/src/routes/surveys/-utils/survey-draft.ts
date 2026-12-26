import type {
    Survey,
    SurveyOption,
    SurveyQuestion,
    SurveyQuestionType,
    SurveySection,
} from '../-types/survey-types';

/**
 * The builder edits a DRAFT: the API shape plus a client-side `key` on every
 * section, question and option so React lists stay stable while rows are added,
 * moved and deleted. Nothing here is sent to the server except through
 * toSurveyPayload.
 */
export interface DraftOption {
    key: string;
    label: string;
    score: number | null;
}

export interface DraftQuestion {
    key: string;
    type: SurveyQuestionType;
    title: string;
    helpText: string;
    required: boolean;
    options: DraftOption[];
    minSelect: number | null;
    maxSelect: number | null;
    scaleMin: number;
    scaleMax: number;
    scaleMinLabel: string;
    scaleMaxLabel: string;
    reverseScored: boolean;
    breakdown: boolean;
}

export interface DraftSection {
    key: string;
    title: string;
    description: string;
    /** The registration-form block, edited with the shared form-field rows. */
    kind?: 'DETAILS';
    questions: DraftQuestion[];
}

export interface DraftSurvey {
    title: string;
    description: string;
    thankYouMessage: string;
    anonymous: boolean;
    minGroupSize: number;
    allowLearners: boolean;
    allowStaff: boolean;
    allowPublic: boolean;
    allowMultiple: boolean;
    /** `datetime-local` text in the admin's own time zone, '' = no bound. */
    startsAt: string;
    endsAt: string;
    targetPackageIds: string[];
    targetPackageSessionIds: string[];
    targetUserIds: string[];
    sections: DraftSection[];
}

export const CHOICE_TYPES: SurveyQuestionType[] = [
    'SINGLE_CHOICE',
    'MULTI_CHOICE',
    'DROPDOWN',
    'RATING',
];
export const TEXT_TYPES: SurveyQuestionType[] = ['SHORT_TEXT', 'LONG_TEXT'];
export const QUESTION_TYPES: SurveyQuestionType[] = [
    'SINGLE_CHOICE',
    'MULTI_CHOICE',
    'DROPDOWN',
    'RATING',
    'SCALE',
    'SHORT_TEXT',
    'LONG_TEXT',
    'DATE',
    'EMAIL',
    'PHONE',
    'NUMBER',
    'URL',
];
/** Types whose options can split the results (the server allows only these). */
export const BREAKDOWN_TYPES: SurveyQuestionType[] = ['SINGLE_CHOICE', 'DROPDOWN'];

export const MAX_QUESTIONS = 300;
export const MAX_OPTIONS = 60;

let counter = 0;
/** A key unique within this page's lifetime; never sent to the server. */
export const newKey = (): string => {
    counter += 1;
    return `k${Date.now().toString(36)}${counter}`;
};

// ── Rating scale presets ─────────────────────────────────────────────────────

export type RatingPresetId = 'agree5' | 'agree5na' | 'satisfaction5' | 'frequency5' | 'yesno';

interface PresetOption {
    label: string;
    score: number | null;
}

/** Labels are English defaults the admin can rename; scores are what averages use. */
export const RATING_PRESETS: Record<RatingPresetId, PresetOption[]> = {
    agree5: [
        { label: 'Strongly disagree', score: 1 },
        { label: 'Disagree', score: 2 },
        { label: 'Neutral', score: 3 },
        { label: 'Agree', score: 4 },
        { label: 'Strongly agree', score: 5 },
    ],
    agree5na: [
        { label: 'Strongly disagree', score: 1 },
        { label: 'Disagree', score: 2 },
        { label: 'Neutral', score: 3 },
        { label: 'Agree', score: 4 },
        { label: 'Strongly agree', score: 5 },
        { label: 'Not applicable', score: null },
    ],
    satisfaction5: [
        { label: 'Very dissatisfied', score: 1 },
        { label: 'Dissatisfied', score: 2 },
        { label: 'Neutral', score: 3 },
        { label: 'Satisfied', score: 4 },
        { label: 'Very satisfied', score: 5 },
    ],
    frequency5: [
        { label: 'Never', score: 1 },
        { label: 'Rarely', score: 2 },
        { label: 'Sometimes', score: 3 },
        { label: 'Often', score: 4 },
        { label: 'Always', score: 5 },
    ],
    yesno: [
        { label: 'No', score: 1 },
        { label: 'Yes', score: 2 },
    ],
};

export const RATING_PRESET_IDS = Object.keys(RATING_PRESETS) as RatingPresetId[];

export const optionsFromPreset = (id: RatingPresetId): DraftOption[] =>
    RATING_PRESETS[id].map((o) => ({ key: newKey(), label: o.label, score: o.score }));

// ── Factories ────────────────────────────────────────────────────────────────

export const newOption = (label = '', score: number | null = null): DraftOption => ({
    key: newKey(),
    label,
    score,
});

export const newQuestion = (type: SurveyQuestionType): DraftQuestion => {
    const base: DraftQuestion = {
        key: newKey(),
        type,
        title: '',
        helpText: '',
        required: false,
        options: [],
        minSelect: null,
        maxSelect: null,
        scaleMin: 1,
        scaleMax: 5,
        scaleMinLabel: '',
        scaleMaxLabel: '',
        reverseScored: false,
        breakdown: false,
    };
    if (type === 'RATING') {
        base.options = optionsFromPreset('agree5');
    } else if (type === 'SINGLE_CHOICE' || type === 'MULTI_CHOICE' || type === 'DROPDOWN') {
        base.options = [newOption('Option 1'), newOption('Option 2')];
    }
    return base;
};

/** A question changed to another type keeps its text; the type's own fields are reset. */
export const retypeQuestion = (q: DraftQuestion, type: SurveyQuestionType): DraftQuestion => {
    if (q.type === type) return q;
    const fresh = newQuestion(type);
    const keepsOptions =
        CHOICE_TYPES.includes(q.type) && CHOICE_TYPES.includes(type) && q.options.length > 0;
    return {
        ...fresh,
        key: q.key,
        title: q.title,
        helpText: q.helpText,
        required: q.required,
        // Choice → choice keeps the options; scores only mean something for a rating.
        options: keepsOptions
            ? q.options.map((o) => ({ ...o, score: type === 'RATING' ? o.score : null }))
            : fresh.options,
    };
};

export const newSection = (title = ''): DraftSection => ({
    key: newKey(),
    title,
    description: '',
    questions: [],
});

export const emptyDraft = (): DraftSurvey => ({
    title: '',
    description: '',
    thankYouMessage: '',
    anonymous: false,
    minGroupSize: 5,
    allowLearners: true,
    allowStaff: false,
    allowPublic: false,
    allowMultiple: false,
    startsAt: '',
    endsAt: '',
    targetPackageIds: [],
    targetPackageSessionIds: [],
    targetUserIds: [],
    sections: [newSection()],
});

/** The draft with its registration-form block first; an existing block is left as it is. */
export const withDetailsSection = (
    d: DraftSurvey,
    title: string,
    questions: DraftQuestion[]
): DraftSurvey =>
    d.sections.some((s) => s.kind === 'DETAILS')
        ? d
        : {
              ...d,
              sections: [{ ...newSection(title), kind: 'DETAILS', questions }, ...d.sections],
          };

/**
 * A saved survey with its public link switched on, everything else as it is. Questions are
 * left out, so the server does not touch them (and it works after responses arrived).
 */
export const withPublicLink = (survey: Survey): Survey => ({
    ...toSurveyPayload(draftFromSurvey(survey), false),
    allow_public: true,
});

// ── Dates ────────────────────────────────────────────────────────────────────

const pad = (n: number) => String(n).padStart(2, '0');

/** ISO UTC → `datetime-local` text in the browser's time zone. */
export const isoToLocalInput = (iso?: string | null): string => {
    if (!iso) return '';
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) return '';
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
};

/** `datetime-local` text → ISO UTC; null when blank or unreadable. */
export const localInputToIso = (text: string): string | null => {
    if (!text.trim()) return null;
    const d = new Date(text);
    return Number.isNaN(d.getTime()) ? null : d.toISOString();
};

// ── API <-> draft ────────────────────────────────────────────────────────────

const toDraftQuestion = (q: SurveyQuestion): DraftQuestion => ({
    key: newKey(),
    type: q.type,
    title: q.title ?? '',
    helpText: q.help_text ?? '',
    required: Boolean(q.required),
    options: (q.options ?? []).map((o) => ({
        key: newKey(),
        label: o.label ?? '',
        score: o.score ?? null,
    })),
    minSelect: q.min_select ?? null,
    maxSelect: q.max_select ?? null,
    scaleMin: q.scale_min ?? 1,
    scaleMax: q.scale_max ?? 5,
    scaleMinLabel: q.scale_min_label ?? '',
    scaleMaxLabel: q.scale_max_label ?? '',
    reverseScored: Boolean(q.reverse_scored),
    breakdown: Boolean(q.breakdown),
});

export const draftFromSurvey = (s: Survey): DraftSurvey => ({
    title: s.title ?? '',
    description: s.description ?? '',
    thankYouMessage: s.thank_you_message ?? '',
    anonymous: Boolean(s.anonymous),
    minGroupSize: s.min_group_size ?? 5,
    allowLearners: s.allow_learners !== false,
    allowStaff: Boolean(s.allow_staff),
    allowPublic: Boolean(s.allow_public),
    allowMultiple: Boolean(s.allow_multiple),
    startsAt: isoToLocalInput(s.starts_at),
    endsAt: isoToLocalInput(s.ends_at),
    targetPackageIds: s.target_package_ids ?? [],
    targetPackageSessionIds: s.target_package_session_ids ?? [],
    targetUserIds: s.target_user_ids ?? [],
    sections: (s.sections ?? []).map((sec) => ({
        key: newKey(),
        title: sec.title ?? '',
        description: sec.description ?? '',
        ...(sec.kind === 'DETAILS' ? { kind: 'DETAILS' as const } : {}),
        questions: (sec.questions ?? []).map(toDraftQuestion),
    })),
});

const blankToNull = (s: string): string | null => (s.trim() ? s.trim() : null);

const toApiQuestion = (q: DraftQuestion): SurveyQuestion => {
    const choice = CHOICE_TYPES.includes(q.type);
    const out: SurveyQuestion = {
        type: q.type,
        title: q.title.trim(),
        help_text: blankToNull(q.helpText),
        required: q.required,
        breakdown: BREAKDOWN_TYPES.includes(q.type) ? q.breakdown : false,
        reverse_scored: q.type === 'RATING' ? q.reverseScored : false,
    };
    if (choice) {
        out.options = q.options.map(
            (o): SurveyOption => ({
                label: o.label.trim(),
                score: q.type === 'RATING' ? o.score : null,
            })
        );
    }
    if (q.type === 'MULTI_CHOICE') {
        out.min_select = q.minSelect;
        out.max_select = q.maxSelect;
    }
    if (q.type === 'SCALE') {
        out.scale_min = q.scaleMin;
        out.scale_max = q.scaleMax;
        out.scale_min_label = blankToNull(q.scaleMinLabel);
        out.scale_max_label = blankToNull(q.scaleMaxLabel);
    }
    return out;
};

/**
 * The request body. `includeSections: false` leaves the structure out: the
 * server rejects any change to the questions once responses exist, so a save
 * after that sends the settings only.
 */
export const toSurveyPayload = (d: DraftSurvey, includeSections: boolean): Survey => {
    const body: Survey = {
        title: d.title.trim(),
        description: blankToNull(d.description),
        thank_you_message: blankToNull(d.thankYouMessage),
        anonymous: d.anonymous,
        min_group_size: d.minGroupSize,
        allow_learners: d.allowLearners,
        allow_staff: d.allowStaff,
        allow_public: d.allowPublic,
        allow_multiple: d.allowMultiple,
        starts_at: localInputToIso(d.startsAt),
        ends_at: localInputToIso(d.endsAt),
        target_package_ids: d.targetPackageIds,
        target_package_session_ids: d.targetPackageSessionIds,
        target_user_ids: d.targetUserIds,
    };
    if (includeSections) {
        body.sections = d.sections
            // A registration form with every field removed is not a page of the survey.
            .filter((s) => !(s.kind === 'DETAILS' && s.questions.length === 0))
            .map(
                (s): SurveySection => ({
                    title: s.title.trim(),
                    description: blankToNull(s.description),
                    ...(s.kind ? { kind: s.kind } : {}),
                    questions: s.questions.map(toApiQuestion),
                })
            );
    }
    return body;
};

// ── Checks (the same rules the server applies, so the admin sees them first) ─

export type DraftProblemCode =
    | 'titleRequired'
    | 'titleTooLong'
    | 'minGroupSize'
    | 'endBeforeStart'
    | 'sectionTitle'
    | 'questionTitle'
    | 'needTwoOptions'
    | 'needOption'
    | 'tooManyOptions'
    | 'optionLabel'
    | 'scaleRange'
    | 'maxSelect'
    | 'tooManyQuestions';

export interface DraftProblem {
    code: DraftProblemCode;
    /** Section / question the problem belongs to, for a message beside it. */
    sectionKey?: string;
    questionKey?: string;
}

export const questionCount = (d: DraftSurvey): number =>
    d.sections.reduce((n, s) => n + s.questions.length, 0);

export function draftProblems(d: DraftSurvey, checkStructure: boolean): DraftProblem[] {
    const out: DraftProblem[] = [];
    if (!d.title.trim()) out.push({ code: 'titleRequired' });
    else if (d.title.trim().length > 500) out.push({ code: 'titleTooLong' });
    if (d.anonymous && d.minGroupSize < 2) out.push({ code: 'minGroupSize' });
    const start = localInputToIso(d.startsAt);
    const end = localInputToIso(d.endsAt);
    if (start && end && new Date(end) <= new Date(start)) out.push({ code: 'endBeforeStart' });

    if (!checkStructure) return out;
    for (const s of d.sections) {
        if (!s.title.trim()) out.push({ code: 'sectionTitle', sectionKey: s.key });
        for (const q of s.questions) {
            const at = { sectionKey: s.key, questionKey: q.key };
            if (!q.title.trim()) out.push({ code: 'questionTitle', ...at });
            if (CHOICE_TYPES.includes(q.type)) {
                if (q.type !== 'RATING' && q.options.length < 2) {
                    out.push({ code: 'needTwoOptions', ...at });
                } else if (q.options.length < 1) {
                    out.push({ code: 'needOption', ...at });
                }
                if (q.options.length > MAX_OPTIONS) out.push({ code: 'tooManyOptions', ...at });
                if (q.options.some((o) => !o.label.trim()))
                    out.push({ code: 'optionLabel', ...at });
            }
            if (
                q.type === 'SCALE' &&
                !(q.scaleMin < q.scaleMax && q.scaleMin >= 0 && q.scaleMax <= 20)
            ) {
                out.push({ code: 'scaleRange', ...at });
            }
            if (q.type === 'MULTI_CHOICE' && q.maxSelect !== null && q.maxSelect < 1) {
                out.push({ code: 'maxSelect', ...at });
            }
        }
    }
    if (questionCount(d) > MAX_QUESTIONS) out.push({ code: 'tooManyQuestions' });
    return out;
}

// ── List helpers ─────────────────────────────────────────────────────────────

/** A copy of `list` with the item at `index` moved by `delta` (-1 up, +1 down). */
export function moveItem<T>(list: T[], index: number, delta: number): T[] {
    const to = index + delta;
    if (index < 0 || index >= list.length || to < 0 || to >= list.length) return list;
    const next = [...list];
    const [item] = next.splice(index, 1);
    next.splice(to, 0, item as T);
    return next;
}

/** A question copied for "Duplicate": new keys, same content. */
export const cloneQuestion = (q: DraftQuestion): DraftQuestion => ({
    ...q,
    key: newKey(),
    options: q.options.map((o) => ({ ...o, key: newKey() })),
});

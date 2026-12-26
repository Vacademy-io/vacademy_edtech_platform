/** Mirrors the backend's snake_case JSON (admin_core_service features/survey). */

export type SurveyStatus = 'DRAFT' | 'PUBLISHED' | 'CLOSED';

export type SurveyQuestionType =
    | 'SINGLE_CHOICE'
    | 'MULTI_CHOICE'
    | 'DROPDOWN'
    | 'RATING'
    | 'SCALE'
    | 'SHORT_TEXT'
    | 'LONG_TEXT'
    | 'DATE'
    | 'EMAIL'
    | 'PHONE'
    | 'NUMBER'
    | 'URL';

export interface SurveyOption {
    id?: string;
    label: string;
    /** What a RATING option counts as in averages; null = left out ("Not applicable"). */
    score?: number | null;
}

export interface SurveyQuestion {
    id?: string;
    type: SurveyQuestionType;
    title: string;
    help_text?: string | null;
    required?: boolean;
    options?: SurveyOption[];
    min_select?: number | null;
    max_select?: number | null;
    scale_min?: number | null;
    scale_max?: number | null;
    scale_min_label?: string | null;
    scale_max_label?: string | null;
    reverse_scored?: boolean;
    breakdown?: boolean;
}

export interface SurveySection {
    id?: string;
    title: string;
    description?: string | null;
    /** 'DETAILS' marks the registration-form block (who the person is); absent for questions. */
    kind?: 'DETAILS' | null;
    questions: SurveyQuestion[];
}

/** What the admin sends to create or save a survey, and gets back. */
export interface Survey {
    id?: string;
    institute_id?: string;
    title: string;
    description?: string | null;
    thank_you_message?: string | null;
    status?: SurveyStatus;
    anonymous: boolean;
    min_group_size: number;
    allow_learners: boolean;
    allow_staff: boolean;
    allow_public: boolean;
    public_slug?: string | null;
    allow_multiple: boolean;
    /** ISO-8601 UTC, null = no bound. */
    starts_at?: string | null;
    ends_at?: string | null;
    /** Courses (package ids) the survey is assigned to. */
    target_package_ids: string[];
    /** Batches (package session ids) the survey is assigned to. */
    target_package_session_ids: string[];
    /** Students assigned one by one (user ids). */
    target_user_ids?: string[];
    /** Omitted on save once responses exist: the questions are then locked. */
    sections?: SurveySection[];
    response_count?: number;
}

export interface SurveyRow {
    id: string;
    title: string;
    status: SurveyStatus;
    anonymous: boolean;
    allow_public: boolean;
    public_slug?: string | null;
    starts_at?: string | null;
    ends_at?: string | null;
    response_count: number;
    question_count: number;
    created_at?: string;
}

// ── Results ──────────────────────────────────────────────────────────────────

export interface OptionCount {
    option_id: string;
    label: string;
    count: number;
    percent: number;
}

export interface QuestionResult {
    question_id: string;
    type: SurveyQuestionType;
    title: string;
    answered: number;
    mean?: number | null;
    favourable_percent?: number | null;
    options?: OptionCount[];
    texts?: string[];
}

export interface SectionResult {
    section_id: string;
    title: string;
    mean?: number | null;
    favourable_percent?: number | null;
    questions: QuestionResult[];
}

export interface SectionScore {
    section_id: string;
    title: string;
    mean?: number | null;
    favourable_percent?: number | null;
}

export interface GroupResult {
    option_id: string;
    label: string;
    responses: number;
    /** False when an anonymous survey's group is under the minimum: no numbers. */
    shown: boolean;
    sections?: SectionScore[];
}

export interface BreakdownResult {
    question_id: string;
    title: string;
    groups: GroupResult[];
}

export interface SurveyResults {
    survey_id: string;
    title: string;
    anonymous: boolean;
    min_group_size: number;
    responses: number;
    /** False when an anonymous survey has fewer responses than the minimum: only the count. */
    shown: boolean;
    sections?: SectionResult[];
    breakdowns?: BreakdownResult[];
}

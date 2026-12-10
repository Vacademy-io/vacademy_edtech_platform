import { queryOptions } from '@tanstack/react-query';
import { BATCH_SUMMARY_REPORT_BASE } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';

/** Section keys of the generated batch report (backend BatchReportSettingConfig). */
export const BATCH_REPORT_SECTIONS = [
    'OVERVIEW',
    'TIMELINE',
    'RESULTS',
    'ASSESSMENTS',
    'STRENGTHS',
    'SUBJECT_PROGRESS',
    'TOP_PERFORMERS',
    'NEEDS_ATTENTION',
    'LEARNER_RESULTS',
    'ACTIVITY',
    'POINTS_BADGES',
] as const;
export type BatchReportSection = (typeof BATCH_REPORT_SECTIONS)[number];

export const BATCH_REPORT_SECTION_META: Record<
    BatchReportSection,
    { label: string; description: string; namesLearners: boolean }
> = {
    OVERVIEW: {
        label: 'Overview',
        description: 'Learners, participation, assessments held and course completion.',
        namesLearners: false,
    },
    TIMELINE: {
        label: 'Timeline progress',
        description: 'Learners active, time, scores, attendance, points and badges over the dates.',
        namesLearners: false,
    },
    RESULTS: {
        label: 'Score bands',
        description: 'Learners at 60% and above, 40 to 60%, under 40%, and where scores fall.',
        namesLearners: false,
    },
    ASSESSMENTS: {
        label: 'Assessments',
        description: 'Average score in each assessment over time, and by subject.',
        namesLearners: false,
    },
    STRENGTHS: {
        label: 'Strengths and weaknesses',
        description: 'Topics the batch answers well and topics to work on.',
        namesLearners: false,
    },
    SUBJECT_PROGRESS: {
        label: 'Course progress',
        description: 'Average completion and time per subject (one batch only).',
        namesLearners: false,
    },
    TOP_PERFORMERS: {
        label: 'Top performers',
        description: 'The ten learners with the highest average score.',
        namesLearners: true,
    },
    NEEDS_ATTENTION: {
        label: 'Needs attention',
        description: 'Learners under 40% or with no assessment attempt.',
        namesLearners: true,
    },
    LEARNER_RESULTS: {
        label: 'All learners',
        description: 'Every learner with their average score.',
        namesLearners: true,
    },
    ACTIVITY: {
        label: 'Most active learners',
        description: 'Top ten by time spent learning (one batch only).',
        namesLearners: true,
    },
    POINTS_BADGES: {
        label: 'Points and badges',
        description: 'Points earned, badges awarded and the top earners.',
        namesLearners: true,
    },
};

export interface BatchTimelinePeriod {
    /** First day of the period inside the dates (yyyy-MM-dd). */
    start: string;
    end: string;
    active_learners: number;
    total_minutes: number | null;
    avg_minutes: number | null;
    slides_opened: number;
    assessments: number;
    attempts: number;
    avg_score: number | null;
    classes_held: number;
    attendance_pct: number | null;
    points: number;
    badges: number;
}

export interface BatchTimeline {
    granularity: 'DAY' | 'WEEK' | 'MONTH';
    periods: BatchTimelinePeriod[];
    /** In date order, oldest first. */
    events: {
        date: string;
        type: 'ASSESSMENT' | 'LIVE_CLASS';
        title: string;
        value: number | null;
        detail: string | null;
    }[];
}

export interface BatchGamification {
    total_points: number;
    learners_earning: number;
    badges_awarded: number;
    top_earners: { user_id: string; full_name: string; points: number }[] | null;
    top_badges: { name: string; icon: string | null; awards: number; learners: number }[] | null;
}

export type BatchLearnerBand = 'STRONG' | 'AVERAGE' | 'WEAK' | 'NOT_ASSESSED';

export interface BatchSummaryReport {
    package_session_id: string | null;
    package_session_ids?: string[] | null;
    batch_name: string | null;
    institute_name: string | null;
    brand_color: string | null;
    logo_url?: string | null;
    start_date: string;
    end_date: string;
    sections: BatchReportSection[];
    enrolled_learners: number;
    learners_assessed: number;
    assessments_held: number;
    total_attempts: number;
    avg_score: number | null;
    participation_rate: number | null;
    learners_truncated: boolean;
    strong_learners: number;
    average_learners: number;
    weak_learners: number;
    not_assessed_learners: number;
    assessments: {
        assessment_id: string;
        name: string;
        date: string | null;
        subject: string | null;
        attempts: number;
        avg_score: number | null;
    }[];
    subject_scores: { subject: string; avg_score: number | null; assessments: number; attempts: number }[];
    topics: {
        topic: string;
        questions: number;
        correct: number;
        accuracy: number | null;
        mastery_level: string | null;
        /** Learners with questions in this topic. */
        learners?: number | null;
        /** Of those, learners under 40% in this topic. */
        learners_struggling?: number | null;
    }[];
    attempts_analyzed: number | null;
    learners: {
        user_id: string;
        full_name: string;
        avg_score: number | null;
        assessments_taken: number;
        band: BatchLearnerBand;
        /** Score in the most recent assessment. */
        latest_score?: number | null;
        /** Latest score minus the average of the earlier ones; null with one assessment. */
        score_change?: number | null;
    }[];
    batches: {
        package_session_id: string;
        learners: number;
        learners_assessed: number;
        avg_score: number | null;
    }[] | null;
    avg_course_completion: number | null;
    avg_time_spent_minutes: number | null;
    avg_concentration: number | null;
    subjects: {
        subject_name: string;
        avg_completion: number | null;
        avg_time_minutes: number | null;
        modules: number;
    }[] | null;
    /** Every assessment attempted in the window, for the assessment picker. */
    available_assessments?: { assessment_id: string; name: string | null; date: string | null }[] | null;
    assessment_ids?: string[] | null;
    activity: {
        rank: number | null;
        user_id: string;
        full_name: string;
        total_time_minutes: number | null;
        daily_avg_minutes: number | null;
        avg_concentration: number | null;
    }[] | null;
    timeline?: BatchTimeline | null;
    gamification?: BatchGamification | null;
}

export interface BatchSummaryRequest {
    /** Omitted for the all-batches report. */
    package_session_id?: string;
    /** Several batches together (two or more); omitted for one batch or all batches. */
    package_session_ids?: string[];
    batch_name?: string;
    start_date: string;
    end_date: string;
    sections?: BatchReportSection[];
    /** Limit the report to these assessments; omitted means all of them. */
    assessment_ids?: string[];
    /** AI sections to add from the analysis already run for this report. */
    ai_sections?: BatchAiSection[];
    /** An earlier analysis of the same batches and assessments, made for other dates. */
    ai_id?: string;
}

/** AI section keys (backend BatchReportAiContent). */
export const BATCH_AI_SECTIONS = ['AI_SUMMARY', 'AI_INSIGHTS', 'AI_RETEACH', 'AI_NEXT_STEPS'] as const;
export type BatchAiSection = (typeof BATCH_AI_SECTIONS)[number];

export const BATCH_AI_SECTION_META: Record<BatchAiSection, { label: string; description: string }> = {
    AI_SUMMARY: { label: 'AI summary', description: 'How the batch is doing, in plain words.' },
    AI_INSIGHTS: { label: 'What we noticed', description: 'Patterns across scores, classes and study.' },
    AI_RETEACH: { label: 'Topics to teach again', description: 'Weak topics and how to teach them.' },
    AI_NEXT_STEPS: { label: 'Recommended next steps', description: 'What to do next, most important first.' },
};

export interface BatchReportAiStatus {
    status: 'NONE' | 'PROCESSING' | 'COMPLETED' | 'FAILED';
    generated_at: string | null;
    /** The latest analysis made for other dates, when there is none for these. */
    earlier?: { id: string; generated_at: string; start_date: string; end_date: string };
}

export type BatchReportAudience = 'TEACHERS' | 'PARENTS';
export type BatchReportChannel = 'EMAIL' | 'WHATSAPP';

export interface BatchReportSendResult {
    audience: BatchReportAudience;
    sent: number;
    skipped: number;
    /** A large batch is still going out. */
    queued?: boolean;
    notes: string[] | null;
}

export interface BatchReportTemplate {
    sections: BatchReportSection[];
    all_sections: BatchReportSection[];
}

export const fetchBatchSummaryReport = async (
    body: BatchSummaryRequest
): Promise<BatchSummaryReport> => {
    const { data } = await authenticatedAxiosInstance.post<BatchSummaryReport>(
        `${BATCH_SUMMARY_REPORT_BASE}/summary`,
        body
    );
    return data;
};

export interface BatchDailyTimeRow {
    date: string;
    avg_minutes: number | null;
    active_learners: number;
    total_minutes: number | null;
}

/** Learning time per day for the same scope, newest 92 days of the window. */
export const fetchBatchDailyTime = async (body: BatchSummaryRequest): Promise<BatchDailyTimeRow[]> => {
    const { data } = await authenticatedAxiosInstance.post<BatchDailyTimeRow[]>(
        `${BATCH_SUMMARY_REPORT_BASE}/daily-time`,
        { ...body, sections: undefined }
    );
    return data;
};

export const getBatchDailyTimeQuery = (body: BatchSummaryRequest) =>
    queryOptions({
        queryKey: ['BATCH_DAILY_TIME', { ...body, assessment_ids: undefined, sections: undefined }],
        queryFn: () => fetchBatchDailyTime(body),
        enabled: !!body.start_date && !!body.end_date,
        staleTime: 60_000,
    });

export const getBatchSummaryReportQuery = (body: BatchSummaryRequest) =>
    queryOptions({
        queryKey: ['BATCH_SUMMARY_REPORT', body],
        queryFn: () => fetchBatchSummaryReport(body),
        enabled: !!body.start_date && !!body.end_date,
        staleTime: 60_000,
    });

export const fetchBatchReportPreview = async (body: BatchSummaryRequest): Promise<string> => {
    const { data } = await authenticatedAxiosInstance.post<{ html: string }>(
        `${BATCH_SUMMARY_REPORT_BASE}/preview`,
        body
    );
    return data.html;
};

export const downloadBatchReportPdf = async (body: BatchSummaryRequest): Promise<Blob> => {
    const { data } = await authenticatedAxiosInstance.post(
        `${BATCH_SUMMARY_REPORT_BASE}/pdf`,
        body,
        {
            responseType: 'blob',
        }
    );
    return data as Blob;
};

export const sendBatchReport = async (
    body: BatchSummaryRequest & {
        audience: BatchReportAudience;
        channel?: BatchReportChannel;
        /** Email: an institute email template; omitted means the default report email. */
        email_template_id?: string;
        /** Email: the institute sender to use; omitted means the utility sender. */
        email_type?: string;
        /** WhatsApp: an approved template; the report PDF is sent as its document header. */
        template_name?: string;
        language_code?: string;
    }
): Promise<BatchReportSendResult> => {
    const { data } = await authenticatedAxiosInstance.post<BatchReportSendResult>(
        `${BATCH_SUMMARY_REPORT_BASE}/send`,
        body
    );
    return data;
};

/** Whether an AI analysis exists for exactly this report (batches, dates and assessments). */
export const fetchBatchReportAiStatus = async (
    body: BatchSummaryRequest
): Promise<BatchReportAiStatus> => {
    const { data } = await authenticatedAxiosInstance.post<BatchReportAiStatus>(
        `${BATCH_SUMMARY_REPORT_BASE}/ai`,
        body
    );
    return data;
};

/** Starts an AI analysis of this report, which uses AI credits. */
export const runBatchReportAi = async (body: BatchSummaryRequest): Promise<BatchReportAiStatus> => {
    const { data } = await authenticatedAxiosInstance.post<BatchReportAiStatus>(
        `${BATCH_SUMMARY_REPORT_BASE}/ai/run`,
        body
    );
    return data;
};

export const getBatchReportTemplateQuery = () =>
    queryOptions({
        queryKey: ['BATCH_REPORT_TEMPLATE'],
        queryFn: async () => {
            const { data } = await authenticatedAxiosInstance.get<BatchReportTemplate>(
                `${BATCH_SUMMARY_REPORT_BASE}/setting`
            );
            return data;
        },
        staleTime: 5 * 60_000,
    });

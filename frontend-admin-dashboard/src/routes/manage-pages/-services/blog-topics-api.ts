/**
 * Blog topic researcher (ai_service /blog-topics/v1).
 *
 * Calls go through authenticatedAxiosInstance, which adds the staff JWT and the
 * institute `clientId`; the server takes the institute from those.
 *
 * An admin turns the researcher on in Settings -> AI Settings -> Blog topic
 * suggestions (creates or resumes the agent). Every call answers 403
 * `not_available` only when Vacademy has switched the feature off.
 */
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { AI_SERVICE_BASE_URL } from '@/constants/urls';
import type { BlogPostTemplate } from './blog-service';

export const BLOG_TOPICS_BASE = `${AI_SERVICE_BASE_URL}/blog-topics/v1`;

export type BlogTopicType =
    | 'COMPARISON'
    | 'ALTERNATIVES'
    | 'BEST_LIST'
    | 'HOW_TO'
    | 'TREND'
    | 'CASE_STUDY';

/** A topic as the Create blog form's fields. */
export interface BlogTopicForm {
    topic_id: string;
    title: string;
    blog_type: BlogTopicType;
    target_keyword: string;
    audience: string | null;
    competitors: string[];
    angle: string;
    questions: string[];
    sources: Array<{ url: string; title: string; source: string }>;
    length: 'SHORT' | 'STANDARD' | 'LONG';
    language: string;
    tone: 'PROFESSIONAL' | 'FRIENDLY';
    lead_campaign_id: string | null;
    category: string | null;
    layout: BlogPostTemplate;
    /** Set for an update topic: the existing post to update instead of writing a new one. */
    refresh_post_id: string | null;
}

export interface BlogTopicSuggestion {
    id: string;
    kind: 'NEW' | 'REFRESH';
    status: string;
    title: string;
    blog_type: BlogTopicType;
    blog_type_label: string;
    target_keyword: string;
    why_now: string | null;
    score: number | null;
    monthly_searches: number | null;
    difficulty: number | null;
    own_rank: number | null;
    /** Evidence count per source: paa, autocomplete, forum, news, competitor, call, chat, ... */
    sources: Record<string, number>;
    expires_at: string | null;
    form: BlogTopicForm;
}

export interface BlogTopicAgent {
    id: string;
    status: 'ACTIVE' | 'PAUSED';
    monthly_usd_cap: number | string | null;
    created_at: string | null;
    last_tick_at: string | null;
    last_error: string | null;
    last_daily_sweep: string | null;
    brief: { audience?: string; offer?: string } | null;
}

export interface BlogTopicAgentState {
    agent: BlogTopicAgent | null;
    topic_counts?: Record<string, number>;
    month_cost_usd?: number;
}

/** True when the researcher is not switched on for this institute (403 not_available). */
export const isNotAvailable = (err: unknown): boolean => {
    const r = (err as { response?: { status?: number; data?: { detail?: { code?: string } } } })
        ?.response;
    return r?.status === 403 && r?.data?.detail?.code === 'not_available';
};

export const getTopicAgent = async (): Promise<BlogTopicAgentState> => {
    const res = await authenticatedAxiosInstance.get(`${BLOG_TOPICS_BASE}/agent`);
    return res.data;
};

export const createTopicAgent = async (): Promise<{ agent: BlogTopicAgent }> => {
    const res = await authenticatedAxiosInstance.post(`${BLOG_TOPICS_BASE}/agent`, {});
    return res.data;
};

/** Turn the researcher on (resume) or off (pause) for the institute. */
export const updateTopicAgent = async (patch: {
    status: 'ACTIVE' | 'PAUSED';
}): Promise<{ agent: BlogTopicAgent }> => {
    const res = await authenticatedAxiosInstance.patch(`${BLOG_TOPICS_BASE}/agent`, patch);
    return res.data;
};

export const runTopicAgent = async (): Promise<void> => {
    await authenticatedAxiosInstance.post(`${BLOG_TOPICS_BASE}/agent/run`, {});
};

export const listTopicSuggestions = async (
    kind?: 'NEW' | 'REFRESH'
): Promise<{ suggestions: BlogTopicSuggestion[]; refreshed_at: string | null }> => {
    const res = await authenticatedAxiosInstance.get(`${BLOG_TOPICS_BASE}/suggestions`, {
        params: { limit: 20, ...(kind ? { kind } : {}) },
    });
    return res.data;
};

/** A draft was saved from this topic: it leaves the list. 409 when someone took it first. */
export const markTopicUsed = async (topicId: string, postId?: string): Promise<void> => {
    await authenticatedAxiosInstance.post(`${BLOG_TOPICS_BASE}/topics/${topicId}/use`, {
        post_id: postId ?? null,
    });
};

/** The reason is shown to the AI, so it stops suggesting topics like this one. */
export const rejectTopic = async (topicId: string, reason: string): Promise<void> => {
    await authenticatedAxiosInstance.post(`${BLOG_TOPICS_BASE}/topics/${topicId}/reject`, {
        reason,
    });
};

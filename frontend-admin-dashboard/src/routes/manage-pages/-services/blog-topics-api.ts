/**
 * Blog topic researcher (ai_service /blog-topics/v1).
 *
 * Calls go through authenticatedAxiosInstance, which adds the staff JWT and the
 * institute `clientId`; the server takes the institute from those.
 *
 * Find topics (Blog -> New post): startFind runs one research run, charged to
 * the institute's AI credits; getFind polls it until it returns ONE topic and
 * why it beat the runners-up. Every call answers 403 `not_available` when
 * Vacademy has switched the feature off.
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

export type FindStep = 'brief' | 'plan' | 'collect' | 'group' | 'measure' | 'rank';

/** What a topic could be worth, from the institute's own fees, enrolments and enquiries. */
export interface FindValue {
    course: string;
    currency: string | null;
    /** What one student pays (`value_from`: paid = real payments, price = list price). */
    student_value: number;
    value_from: 'paid' | 'price' | null;
    /** Enquiry-to-student rate (`rate_from`: course = this course's own, institute = all enquiries). */
    rate: number;
    rate_from: 'course' | 'institute' | null;
    stage: 'BUYING' | 'CONSIDERING' | 'LEARNING';
    per_lead: number;
    /** Set only when the keyword's monthly searches are known. */
    monthly: number | null;
    leads: number | null;
    students: number | null;
}

/** The topic a Find run picked, with the Create blog form's fields. */
export interface FoundTopic {
    id: string;
    kind: 'NEW' | 'REFRESH';
    title: string;
    format: BlogTopicType;
    blog_type_label: string;
    primary_keyword: string;
    why_now: string | null;
    score: number | null;
    metrics: { volume?: number | null; difficulty?: number | null; own_rank?: number | null };
    evidence: { sources?: Record<string, number> };
    form: BlogTopicForm;
}

/** A rival the topic goes up against: named in it, or ranking for its keyword today. */
export interface FindRival {
    name: string;
    rating: number | null;
    reviews: number | null;
    /** leads = named by your leads on calls, maps = near you on Google Maps, search = ranks for your searches */
    source: 'leads' | 'maps' | 'search' | null;
    rank: number | null;
}

export interface FindWhy {
    score: number;
    reasons: string[];
    competing_with?: FindRival[];
    value?: FindValue | null;
    /** The summary of the context the topic was found with, when one was added. */
    context?: string | null;
    /** The growth plan's summary: where the money is and what the blog should do. */
    plan?: string | null;
    versus: Array<{ id: string; title: string; score: number; lost_on: string }>;
    notes: string[];
}

export interface FindJob {
    id: string;
    status: 'running' | 'done' | 'failed';
    step: FindStep | null;
    steps: FindStep[];
    error: string | null;
    credits: number | null;
    /** Topics already shown in this sitting (Find another); 0 on a first Find. */
    shown?: number;
    /** Set when done; null when nothing new was found. */
    topic?: FoundTopic | null;
    why?: FindWhy | null;
}

/** How a context steers Find topics: connected to what the institute sells, or only the context. */
export type ContextMode = 'WITH_INSTITUTE' | 'ONLY';

/** Start a Find run. 402 `no_credits`, 429 `monthly_cap`. A run already going comes back as is. */
export const startFind = async (
    excludeIds: string[],
    context?: { id: string; mode: ContextMode } | null
): Promise<FindJob> => {
    const res = await authenticatedAxiosInstance.post(`${BLOG_TOPICS_BASE}/find`, {
        exclude_ids: excludeIds,
        ...(context ? { context_id: context.id, mode: context.mode } : {}),
    });
    return res.data;
};

export type ContextKind = 'URL' | 'FILE' | 'YOUTUBE' | 'MEDIA' | 'KB' | 'NOTE';

/** One source: a link (URL, FILE, YOUTUBE, MEDIA) or text (KB, NOTE) in `value`. */
export interface ContextSourceIn {
    kind: ContextKind;
    value: string;
    title?: string | null;
    /** MEDIA: its length in minutes, when known (for the estimate). */
    minutes?: number | null;
}

export interface ContextSourceRead {
    kind: ContextKind;
    title: string | null;
    url: string | null;
    ok?: boolean;
    error?: string | null;
    minutes?: number | null;
    chars?: number;
}

export interface ContextBrief {
    summary: string;
    subjects: string[];
    facts: Array<{ fact: string; url: string | null; source: string }>;
    questions: string[];
    search_terms: string[];
}

export interface ContextJob {
    id: string;
    status: 'running' | 'done' | 'failed';
    step: 'read' | 'digest' | null;
    error: string | null;
    credits: number | null;
    sources: ContextSourceRead[] | null;
    brief: ContextBrief | null;
}

export interface ContextEstimate {
    text_credits: number;
    media_minutes: number;
    credits_per_media_minute: number;
    media_credits: number;
    total_credits: number;
    balance?: number;
}

export const estimateContext = async (sources: ContextSourceIn[]): Promise<ContextEstimate> => {
    const res = await authenticatedAxiosInstance.post(`${BLOG_TOPICS_BASE}/context/estimate`, {
        sources,
    });
    return res.data;
};

/** Read the sources and make the context brief (poll getContext). 402 `no_credits`. */
export const startContext = async (sources: ContextSourceIn[]): Promise<ContextJob> => {
    const res = await authenticatedAxiosInstance.post(`${BLOG_TOPICS_BASE}/context`, { sources });
    return res.data;
};

export const getContext = async (jobId: string): Promise<ContextJob> => {
    const res = await authenticatedAxiosInstance.get(`${BLOG_TOPICS_BASE}/context/${jobId}`);
    return res.data;
};

export const getFind = async (jobId: string): Promise<FindJob> => {
    const res = await authenticatedAxiosInstance.get(`${BLOG_TOPICS_BASE}/find/${jobId}`);
    return res.data;
};

/** Images for a written post: a cover and up to two inside the article. */
export interface ImageOptions {
    cover: 'AI' | 'LIBRARY' | 'NONE';
    inline: 0 | 1 | 2;
    /** For the images inside: the institute's media library first, AI only, or the library only. */
    source: 'LIBRARY_FIRST' | 'AI' | 'LIBRARY';
}

export type PostLength = 'SHORT' | 'STANDARD' | 'LONG';

/** Chosen before writing (Use this topic) and in the Blog engine's settings. */
export interface WriteOptions {
    /** null = the topic's own length. */
    length: PostLength | null;
    images: ImageOptions;
    /** A context read next to Find topics: the writer cites its facts. */
    context_id?: string | null;
}

export const DEFAULT_WRITE_OPTIONS: WriteOptions = {
    length: null,
    images: { cover: 'AI', inline: 1, source: 'LIBRARY_FIRST' },
};

/** What writing will cost in AI credits, roughly (text by length + every image it may generate). */
export interface WriteEstimate {
    length: PostLength;
    text_credits: number;
    image_credits: number;
    credits_per_image: number;
    max_generated_images: number;
    total_credits: number;
    balance?: number;
    /** Blog engine: credits for one run (posts per run x one post). */
    per_run_credits?: number;
}

/** The post the writer produced, ready for the editor's fields. */
export interface WrittenPost {
    title: string;
    slug: string;
    excerpt: string;
    content_html: string;
    seo_title: string;
    seo_description: string;
    category: string | null;
    tags: string[];
    template: BlogPostTemplate;
    recommended_course_ids: string[];
    cover_image_url: string | null;
    images_generated: number;
    /** True when the automatic check still found problems after one rewrite. */
    needs_review: boolean;
    review_notes: string[];
    sources: Array<{ url: string; title?: string | null }>;
    topic_id: string;
}

export type WriteStep = 'research' | 'outline' | 'write' | 'check' | 'images' | 'seo';

export interface WriteJob {
    id: string;
    status: 'running' | 'done' | 'failed';
    step: WriteStep | null;
    steps: WriteStep[];
    error: string | null;
    credits: number | null;
    topic_id: string | null;
    post?: WrittenPost;
}

/** Write the post for a topic. 402 `no_credits`. A write already going comes back as is. */
export const startWrite = async (topicId: string, options?: WriteOptions): Promise<WriteJob> => {
    const res = await authenticatedAxiosInstance.post(
        `${BLOG_TOPICS_BASE}/topics/${topicId}/write`,
        options ?? DEFAULT_WRITE_OPTIONS
    );
    return res.data;
};

export const estimateWrite = async (
    topicId: string,
    options: WriteOptions
): Promise<WriteEstimate> => {
    const res = await authenticatedAxiosInstance.post(
        `${BLOG_TOPICS_BASE}/topics/${topicId}/write/estimate`,
        options
    );
    return res.data;
};

export const getWrite = async (jobId: string): Promise<WriteJob> => {
    const res = await authenticatedAxiosInstance.get(`${BLOG_TOPICS_BASE}/write/${jobId}`);
    return res.data;
};

/** One share per article type; 'best' = a run that took the best topic whatever its type. Runs saved
 * before one share per type say compare / lists / guides. */
export type EngineGroup =
    | 'comparison'
    | 'alternatives'
    | 'best_list'
    | 'how_to'
    | 'trend'
    | 'case_study'
    | 'best'
    | 'compare'
    | 'lists'
    | 'guides';
export type EngineMixKey = 'comparison' | 'alternatives' | 'best_list' | 'how_to' | 'trend' | 'case_study';

export type EngineRepeat = 'DAILY' | 'WEEKLY' | 'BIWEEKLY' | 'MONTHLY' | 'CUSTOM';

/** When the engine writes a post. ISO weekdays: 1 = Monday ... 7 = Sunday. */
export interface EngineSchedule {
    repeat: EngineRepeat;
    /** CUSTOM: every N days / weeks. */
    every: number;
    unit: 'DAY' | 'WEEK';
    weekdays: number[];
    /** MONTHLY; 31 = the month's last day. */
    day_of_month: number;
    /** HH:MM in tz. */
    time: string;
    /** null = the institute's time zone. */
    tz: string | null;
    start_date: string | null;
}

export interface EngineSettings {
    enabled: boolean;
    schedule: EngineSchedule;
    length: PostLength | null;
    images: ImageOptions;
    mix: Record<EngineMixKey, number>;
    /** MIX: follow the shares; BEST: always the best topic, whatever its type. */
    mix_mode?: 'MIX' | 'BEST';
    approval: 'REVIEW' | 'AUTO_PUBLISH';
    reviewer_emails: string[];
    /** What the posts should be about beyond the courses; read once, again when they change. */
    context_sources: ContextSourceIn[];
    context_mode: ContextMode;
    monthly_credit_limit: number | null;
    author_name: string | null;
    /** Posts written each time the engine runs (1 to 3), each on its own topic. */
    posts_per_run?: number;
    /** a website engine's competitors (their websites); empty = the ones the engine found itself */
    competitors?: string[];
}

/** What the engine researched and checked before picking a topic (runs from 22 Dec 2026 on). */
export interface ResearchTrail {
    sources: Array<{ key: string; label: string; count: number }>;
    new_signals: number;
    considered: number;
    posts_checked: number;
    score: number;
    checks: Array<{ key: string; label: string; result: string | null; points: number; max: number }>;
    top_results: Array<{ title: string | null; domain: string | null; position: number | null }>;
    keyword: string | null;
    questions: string[];
    /** The website page the post leads to, and whether no post led there before. */
    target_page?: string | null;
    fills_gap?: boolean;
    /** competitors already writing about this topic */
    competitors_covering?: string[];
    /** The real words behind the topic, grouped (only groups with something in them). */
    evidence?: {
        searches?: EvidenceItem[];
        questions?: EvidenceItem[];
        news?: EvidenceItem[];
        competitors?: EvidenceItem[];
    };
    /** One line: how much was read and compared. */
    summary?: string;
}

/** A phrase, question, headline or competitor post the research found, and where. */
export interface EvidenceItem {
    text: string;
    url?: string;
    where?: string;
}

/** What a website's engine learned from the website (its pages and posts, no AI credits). */
export interface SiteLearning {
    learning: boolean;
    learned_at: string | null;
    sitemap_urls: number;
    posts: Array<{ title: string; url: string; words: number | null }>;
    /** Selling pages by kind: compare, industry, use_case, pricing, demo, product. */
    pages: Record<string, number>;
    gaps: Array<{ path: string; url: string; kind: string; title: string | null }>;
    style: {
        posts?: number;
        median_words?: number | null;
        avg_sections?: number;
        faq?: number;
        takeaways?: number;
        sources?: number;
        tables?: number;
        language?: string | null;
        money?: string | null;
        top_links?: string[];
    };
}

export interface EngineRun {
    id: string;
    day: string;
    at: string;
    by: string;
    group: EngineGroup;
    status: 'drafted' | 'published' | 'skipped' | 'failed';
    reason?: string;
    topic_title?: string;
    topic_keyword?: string;
    /** Why the topic was picked (runs from 22 Dec 2026 on). */
    why?: FindWhy | null;
    /** What was researched and checked before picking it. */
    research?: ResearchTrail | null;
    /** Readers its post brought in the last 30 days (published posts). */
    traffic?: PostTraffic | null;
    /** With several posts per run: this post's number and how many the run wrote. */
    post_no?: number;
    posts?: number;
    post_id?: string;
    post_title?: string;
    needs_review?: boolean;
    credits: number;
    /** The post as it is now: published later, taken down (archived) or deleted since the run. */
    post_status?: 'published' | 'drafted' | 'archived' | 'deleted';
    /** The post's address on the website, when it is live there. */
    post_url?: string;
}

/** The engine's context as last read. `read` false = the saved sources are read on the next post. */
export type EngineContext =
    | { set: false }
    | {
          set: true;
          read: boolean;
          read_at: string | null;
          summary: string | null;
          sources: ContextSourceRead[] | null;
          /** AI credits reading the sources costs (once, until they change). */
          read_credits: number;
      };

/** What a website engine learned from its competitors' websites (read weekly, no AI credits). */
export interface CompetitionSummary {
    /** the competitors read: the listed ones, else the ones the engine found */
    listed: string[];
    read_at: string | null;
    competitors: {
        host: string;
        ok: boolean;
        posts: number;
        types: Record<string, number>;
        /** Google Trends for the competitor's name (India by default) */
        search?: CompetitorSearch | null;
    }[];
    own_search?: CompetitorSearch | null;
    /** topics two or more competitors write about and the website does not: picked first */
    gaps: { title: string; hosts: string[]; posts: number }[];
    /** a searched competitor's pricing and alternatives */
    brand_topics: { host: string; kind: 'pricing' | 'alternatives'; text: string; trend: string }[];
    groups: number;
}

export interface CompetitorSearch {
    name: string;
    avg: number;
    trend: 'rising' | 'falling' | 'steady';
    change: number;
    searched: boolean;
}

/** A website's Google Search Console: the real searches it shows up for (last 28 days). */
export interface SearchConsoleSummary {
    /** the platform has a Google account to read Search Console with */
    configured: boolean;
    /** the address the website owner adds as a user in Search Console */
    email: string | null;
    connected: boolean;
    property: string | null;
    checked_at: string | null;
    /** not_configured, no_access, unreachable or google_<status> */
    error: string | null;
    period: { start: string; end: string } | null;
    totals: { searches: number; impressions: number; clicks: number } | null;
    /** searches the website nearly ranks for: the engine picks these first */
    opportunities: { query: string; impressions: number; clicks: number; position: number; page?: string | null }[];
}

export interface EngineState {
    settings: EngineSettings;
    runs: EngineRun[];
    context: EngineContext;
    /** Local time of the next post, or null when off. */
    next_run_at: string | null;
    /** AI credits one post costs, roughly (finding + writing + images). */
    per_post: WriteEstimate;
    last_run_day: string | null;
    running: boolean;
    running_step: string | null;
    /** When the running post started (for the time it has taken). */
    running_since?: string | null;
    /** With several posts per run: which post is being written, of how many. */
    running_post?: number | null;
    running_posts?: number | null;
    /** A run's steps in order. */
    steps?: string[];
    /** A website's engine: what it learned from the website. */
    site?: SiteLearning | null;
    search_console?: SearchConsoleSummary | null;
    competition?: CompetitionSummary | null;
    queue?: QueuedTopic[];
    traffic?: EngineTraffic | null;
    queue_size?: number;
    /** picking the next topics now (not writing) */
    planning?: boolean;
    /** why the last picking added nothing (credits, no topics) */
    plan_note?: string | null;
    credits_this_month: number;
    next_group: EngineGroup;
    tz: string;
}

/** engine_id query param: a website's engine; none = the institute's own. */
const engineParams = (engineId?: string | null) => (engineId ? { params: { engine_id: engineId } } : {});

export const getEngine = async (engineId?: string | null): Promise<EngineState> => {
    const res = await authenticatedAxiosInstance.get(`${BLOG_TOPICS_BASE}/engine`, engineParams(engineId));
    return res.data;
};

export const saveEngine = async (settings: EngineSettings, engineId?: string | null): Promise<EngineState> => {
    const res = await authenticatedAxiosInstance.put(
        `${BLOG_TOPICS_BASE}/engine`,
        settings,
        engineParams(engineId)
    );
    return res.data;
};

/** Run now: find a topic, write it and save a draft. 409 `running`, 402 `no_credits`. */
/** Read the website again (its posts, selling pages, gaps and house style). */
export const learnWebsite = async (engineId: string): Promise<void> => {
    await authenticatedAxiosInstance.post(`${BLOG_TOPICS_BASE}/engine/learn`, {}, { params: { engine_id: engineId } });
};

export const checkSearchConsole = async (engineId: string): Promise<SearchConsoleSummary> => {
    const res = await authenticatedAxiosInstance.post(
        `${BLOG_TOPICS_BASE}/engine/search-console`,
        {},
        { params: { engine_id: engineId } }
    );
    return res.data;
};

export const planEngine = async (engineId?: string | null): Promise<void> => {
    await authenticatedAxiosInstance.post(`${BLOG_TOPICS_BASE}/engine/plan`, {}, {
        params: engineId ? { engine_id: engineId } : {},
    });
};

export const changeQueuedTopic = async (
    topicId: string,
    reason: string | null,
    engineId?: string | null
): Promise<EngineState & { changed?: { replaced_by: string | null; picking_new: boolean } }> => {
    const res = await authenticatedAxiosInstance.post(
        `${BLOG_TOPICS_BASE}/engine/queue/change`,
        { topic_id: topicId, reason: reason || null },
        { params: engineId ? { engine_id: engineId } : {} }
    );
    return res.data;
};

export const runEngine = async (engineId?: string | null): Promise<void> => {
    await authenticatedAxiosInstance.post(`${BLOG_TOPICS_BASE}/engine/run`, {}, engineParams(engineId));
};

/** The API error code (`no_credits`, `monthly_cap`, `not_available`, ...) and its message. */
/**
 * One blog engine of the institute. destination_id null = the institute's own engine (writes about the
 * institute, posts on its own sites); set = a website's engine (writes about that website's product,
 * posts go to that website only).
 */
export interface BlogEngineSummary {
    id: string;
    name: string | null;
    destination_id: string | null;
    website: { name: string | null; blog_url: string } | null;
    enabled: boolean;
    approval: 'REVIEW' | 'AUTO_PUBLISH';
    next_run_at: string | null;
    last_run: EngineRun | null;
    /** a website engine: whether the website really shows the posts */
    connection?: WebsiteConnection | null;
}

/** Checked on the website itself: its newest post opens there (cached about 10 minutes). */
export interface WebsiteConnection {
    state: 'connected' | 'updating' | 'hook_failed' | 'no_hook' | 'not_showing' | 'waiting' | 'paused';
    label: string;
    detail: string;
    post_url?: string;
}

export interface PostTraffic {
    visitors: number;
    views: number;
    from_search: number;
    visitors_7d: number;
    /** Google Search for the post's page, last 28 days (Search Console connected) */
    google?: { impressions: number; clicks: number; position: number | null } | null;
}

/** What the engine's posts brought: counted on the pages showing them. */
export interface EngineTraffic {
    days: number;
    posts_live: number;
    visitors: number;
    views: number;
    from_search: number;
    visitors_7d: number;
    google_clicks: number | null;
    google_impressions: number | null;
    top: (PostTraffic & { post_id: string; title: string | null; url: string | null })[];
    daily: { day: string; visitors: number }[];
    /** the one post these results are for; null = all the engine's posts */
    post_id?: string | null;
    /** the same totals for the period just before; null = not worked out */
    previous?: { visitors: number; from_search: number } | null;
    /** the published posts the results can be filtered to */
    posts?: { post_id: string; title: string | null }[];
}

/** The periods the Results card offers, in days. */
export const TRAFFIC_PERIODS = [7, 30, 90, 365] as const;

/** Results for another period, or for one post. */
export const getEngineTraffic = async (
    engineId: string | null,
    days: number,
    postId: string | null
): Promise<EngineTraffic> => {
    const res = await authenticatedAxiosInstance.get(`${BLOG_TOPICS_BASE}/engine/traffic`, {
        params: { days, ...(engineId ? { engine_id: engineId } : {}), ...(postId ? { post_id: postId } : {}) },
    });
    return res.data;
};

/** One of the next topics, picked ahead: written at planned_for unless someone changes it. */
export interface QueuedTopic {
    topic_id: string;
    title: string | null;
    keyword: string | null;
    format: string | null;
    group: string;
    why: EngineRun['why'];
    research: ResearchTrail | null;
    planned_for: string | null;
}

export const listEngines = async (): Promise<BlogEngineSummary[]> => {
    const res = await authenticatedAxiosInstance.get(`${BLOG_TOPICS_BASE}/engines`);
    return res.data.engines;
};

export const addEngine = async (destinationId: string): Promise<BlogEngineSummary> => {
    const res = await authenticatedAxiosInstance.post(`${BLOG_TOPICS_BASE}/engines`, {
        destination_id: destinationId,
    });
    return res.data.engine;
};

export const removeEngine = async (engineId: string): Promise<void> => {
    await authenticatedAxiosInstance.delete(`${BLOG_TOPICS_BASE}/engines/${engineId}`);
};

export const apiError = (err: unknown): { code?: string; message?: string } =>
    (err as { response?: { data?: { detail?: { code?: string; message?: string } } } })?.response
        ?.data?.detail ?? {};

/** True when Vacademy has switched the feature off (403 not_available). */
export const isNotAvailable = (err: unknown): boolean => {
    const r = (err as { response?: { status?: number; data?: { detail?: { code?: string } } } })
        ?.response;
    return r?.status === 403 && r?.data?.detail?.code === 'not_available';
};

export const getTopicAgent = async (): Promise<BlogTopicAgentState> => {
    const res = await authenticatedAxiosInstance.get(`${BLOG_TOPICS_BASE}/agent`);
    return res.data;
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

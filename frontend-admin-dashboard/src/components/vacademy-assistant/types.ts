// Types for the Vacademy Assistant widget. The SSE payload shapes mirror
// ai_service app/routers/assistant.py / assistant_service.py.

export type AssistantRole = 'user' | 'assistant' | 'action' | 'status';

/** GET /assistant/capabilities — the tool groups THIS caller may use. */
export interface AssistantCapabilities {
    groups: Array<{ key: string; mode: 'READ' | 'WRITE'; tools: string[] }>;
}

/**
 * `applying`: another Confirm of the same card is already running it. `expired`: the card can no
 * longer be confirmed (it timed out, or its chat was reopened from the history).
 */
export type AssistantActionStatus =
    | 'pending'
    | 'working'
    | 'applying'
    | 'executed'
    | 'cancelled'
    | 'failed'
    | 'expired';

/** A proposed write awaiting the user's Confirm/Cancel (nonce-backed card). */
export interface AssistantAction {
    actionId: string;
    summary: string;
    status: AssistantActionStatus;
    /** What changes, one line each (e.g. a lead and its status from → to). */
    details?: string[];
    /** What the user should know before confirming (shown highlighted). */
    warnings?: string[];
    /** True while a confirmed action runs in the background; `progress` is its latest step. */
    background?: boolean;
    progress?: AssistantActionProgress;
}

/** A background action's latest step, polled from GET .../action/{id}. */
export interface AssistantActionProgress {
    step?: string;
    done?: number | null;
    total?: number | null;
}

/** A file attached in the chat (the server keeps it; the model reads it with read_attachment). */
export interface AssistantAttachment {
    id: string;
    filename: string;
    rowCount: number;
}

/** `event: ui_navigate` — the assistant moved the portal to a page (the panel stays open). */
export interface AssistantNavigateData {
    to: string;
    search?: Record<string, string>;
    reason?: string | null;
}

/**
 * A training video or webinar recording suggested under an answer, matched to the question by
 * the help search (ai_service assistant_related_videos.py).
 */
export interface AssistantVideo {
    id: string;
    kind: 'training' | 'webinar';
    title: string;
    /** Where it sits in the Training library, e.g. "LMS › Assessments"; empty for webinars. */
    section?: string;
    url: string;
}

export interface AssistantMessage {
    id: string;
    role: AssistantRole;
    content: string;
    /** True while assistant tokens are still streaming into this bubble. */
    streaming?: boolean;
    /** Present when role === 'action'. */
    action?: AssistantAction;
    /** ISO time the message was written (shown as a subtle timestamp). */
    createdAt?: string;
    /** Follow-up questions offered after an assistant answer (at most three). */
    suggestions?: string[];
    /** Videos on the answer's topic, shown as cards under it (at most three). */
    videos?: AssistantVideo[];
    /** Files the user attached with this message. */
    attachments?: AssistantAttachment[];
}

/** `event: action_request` — the backend proposed a write and wants confirmation. */
export interface AssistantActionRequestData {
    action_id: string;
    tool: string;
    summary: string;
    expires_at?: string;
    details?: string[];
    warnings?: string[];
}

export type AssistantStatus = 'idle' | 'connecting' | 'streaming' | 'error';

/** `event: token`  — a streamed chunk of the assistant's answer. */
export interface AssistantTokenData {
    content: string;
}

/** `event: message` — a persisted message row. */
export interface AssistantMessageData {
    id: number | string;
    type: 'user' | 'assistant' | 'tool_call' | 'tool_result';
    content: string;
    metadata?: Record<string, unknown> | null;
    created_at?: string;
    /** Follow-up questions for an assistant answer (also in metadata.suggestions). */
    suggestions?: string[];
    /** Videos on the answer's topic (also in metadata.videos). */
    videos?: unknown;
}

/** GET /assistant/sessions — one of the caller's chats. */
export interface AssistantChatSummary {
    id: string;
    title: string;
    last_active: string | null;
    message_count: number;
    is_open: boolean;
}

export interface AssistantChatList {
    items: AssistantChatSummary[];
    page: number;
    page_size: number;
    has_more: boolean;
}

/** GET /assistant/sessions/{id} — one chat as the panel shows it. */
export interface AssistantChatView {
    id: string;
    title: string;
    is_open: boolean;
    last_active: string | null;
    messages: Array<{
        id: string;
        role: 'user' | 'assistant' | 'action';
        content: string;
        created_at?: string | null;
        suggestions?: string[] | null;
        videos?: unknown;
        action?: {
            summary: string;
            status: 'pending' | 'applying' | 'executed' | 'cancelled' | 'failed' | 'expired';
            details?: string[] | null;
            warnings?: string[] | null;
        } | null;
    }>;
}

/** A past chat open in the panel: read-only until it is continued. */
export interface AssistantPastChat {
    id: string;
    title: string;
}

/** `event: error` — a recoverable error (e.g. code 402 = out of credits). */
export interface AssistantErrorData {
    type?: string;
    code?: number;
    message: string;
    /** 'top_up': out of credits and this user can add credits. */
    action?: 'top_up';
}

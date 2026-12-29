/**
 * Unified Send Service
 *
 * Single API for sending WhatsApp, Email, Push, and System Alert notifications.
 * Handles sync (<=100 recipients) and async batch (>100) automatically.
 */

import { NOTIFICATION_SERVICE_BASE } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';

const UNIFIED_SEND_BASE = `${NOTIFICATION_SERVICE_BASE}/send`;

// ==================== Types ====================

export interface UnifiedSendRecipient {
    phone?: string;
    email?: string;
    userId?: string;
    name?: string;
    variables?: Record<string, string>;
}

export interface UnifiedSendOptions {
    // Email
    emailSubject?: string;
    emailBody?: string;
    /** Sender key from the institute's email settings (EMAIL_SETTING.data.<type>). */
    emailType?: string;
    /** Copies for this send only, each recipient's email copied once. Unset = the CC settings. */
    cc?: string[];
    ccMode?: 'CC' | 'BCC';
    commercialBulk?: boolean;
    fromEmail?: string;
    fromName?: string;

    // WhatsApp
    headerType?: 'image' | 'video' | 'document';
    headerUrl?: string;
    /** Channel id of the WhatsApp number to send from (the sender picker); empty = default. */
    whatsappSender?: string;
    buttonUrlParams?: Record<string, string>;

    // Push
    pushTitle?: string;
    pushBody?: string;
    pushData?: Record<string, string>;

    // General
    source?: string;
    sourceId?: string;
    /**
     * Recipients in the whole send when it goes out in parts (same sourceId on each). The server
     * checks credits for all of them on the first part.
     */
    plannedTotal?: number;
}

export interface UnifiedSendRequest {
    instituteId: string;
    channel: 'WHATSAPP' | 'EMAIL' | 'PUSH' | 'SYSTEM_ALERT';
    templateName?: string;
    languageCode?: string;
    recipients: UnifiedSendRecipient[];
    options?: UnifiedSendOptions;
    /**
     * Queue the send as a durable batch even under the 100-recipient sync
     * threshold. Set this for bulk sends — the sync path sends one provider
     * call per recipient inside the request and can hit gateway/internal
     * timeouts; the response then carries batchId for polling.
     */
    forceAsync?: boolean;
}

/**
 * A bulk email to learners named by id. The server reads each learner's row while it sends and
 * fills their variables the way this app does, so the browser sends ids instead of every
 * recipient's variables and the send runs on even if the tab is closed.
 */
export interface UnifiedSendLearners {
    userIds: string[];
    /** Variables that are the same for every learner (institute details, today's date). */
    sharedVariables: Record<string, string>;
    /** The message has no {{variables}}: each learner gets only name and email. */
    minimalVariables: boolean;
    /** This app's origin, for {{student_unique_link}}. */
    studentLinkBase: string;
    /** toLocaleDateString()'s format as a java.time pattern, for {{registration_date}}. */
    datePattern?: string;
    timeZone?: string;
}

export interface UnifiedSendLearnersRequest extends Omit<UnifiedSendRequest, 'recipients'> {
    channel: 'EMAIL';
    learners: UnifiedSendLearners;
}

export interface RecipientResult {
    phone?: string;
    email?: string;
    success: boolean;
    /**
     * BLOCKED_NO_CREDITS: the institute had no free emails or credits left, so this email was not
     * sent; it is kept under Settings → Email usage to resend after a top-up.
     */
    status:
        | 'SENT'
        | 'FAILED'
        | 'SKIPPED_OPT_OUT'
        | 'QUEUED'
        | 'DEFERRED'
        | 'SKIPPED_UNSUBSCRIBED'
        | 'SKIPPED_BLOCKED'
        | 'BLOCKED_NO_CREDITS';
    error?: string;
    /**
     * Provider message id (WhatsApp wamid) for an accepted send. Feed it to getDeliveryStatus to
     * find out what actually happened — `status: 'SENT'` above only means the provider took it.
     */
    messageId?: string;
}

export interface DeliveryStatus {
    messageId: string;
    /** PENDING = no verdict from the provider yet. It is a "still waiting", never a failure. */
    status: 'PENDING' | 'SENT' | 'DELIVERED' | 'READ' | 'FAILED';
    errorCode?: string;
    errorMessage?: string;
    reportedAt?: string;
    /** True once the outcome can no longer change, so a poller knows to stop. */
    settled: boolean;
}

export interface UnifiedSendResponse {
    batchId?: string;
    total: number;
    accepted: number;
    failed: number;
    /**
     * INSUFFICIENT_CREDITS: a bulk email the institute could not pay for was refused whole —
     * nothing went out (accepted = 0). Each result's `error` says what it needed.
     */
    status: 'COMPLETED' | 'PROCESSING' | 'PARTIAL' | 'FAILED' | 'STOPPED' | 'INSUFFICIENT_CREDITS';
    results?: RecipientResult[];
}

/** Copy shown when a bulk email was refused for lack of free emails or credits. */
export const INSUFFICIENT_EMAIL_CREDITS_MESSAGE =
    'Not sent: there are not enough free emails or credits for this send. Add credits, then send again.';

/** Per-recipient label for an email held back for lack of credits. */
export const BLOCKED_NO_CREDITS_LABEL = 'Not sent — no credits';

/** The server's reason for a refused bulk email, or our own plain copy. */
export function insufficientCreditsMessage(response: UnifiedSendResponse): string {
    return response.results?.find((r) => r.error)?.error ?? INSUFFICIENT_EMAIL_CREDITS_MESSAGE;
}

/** Where one bulk email send stands, summed over its parts. See BulkSendProgressService. */
export interface BulkSendProgress {
    sendId: string;
    source?: string;
    status: 'QUEUED' | 'SENDING' | 'PAUSED' | 'COMPLETED' | 'PARTIAL' | 'STOPPED' | 'FAILED';
    total: number;
    sent: number;
    failed: number;
    parts: number;
    /** While QUEUED: about how long until the first email goes out. */
    startsInSeconds?: number | null;
    /** While PAUSED (platform daily limit reached): about how long until it carries on. */
    resumesInSeconds?: number | null;
    /** While not finished: about how long until the last email goes out. */
    finishInSeconds?: number | null;
    /** This send's current speed, emails a minute. */
    ratePerMinute?: number | null;
    otherInstitutesSending: number;
    /** The shared platform budget, not the institute's own limit, sets the speed right now. */
    platformBusy: boolean;
    message?: string | null;
    createdAt?: string;
    completedAt?: string | null;
}

export const UNFINISHED_SEND_STATUSES: BulkSendProgress['status'][] = ['QUEUED', 'SENDING', 'PAUSED'];

// ==================== API Functions ====================

/**
 * Send a notification via the unified API.
 * For <=100 recipients, returns results immediately.
 * For >100 recipients, returns a batchId for polling.
 */
export async function sendNotification(
    request: UnifiedSendRequest
): Promise<UnifiedSendResponse> {
    const response = await authenticatedAxiosInstance.post<UnifiedSendResponse>(
        UNIFIED_SEND_BASE,
        request
    );
    return response.data;
}

/** Queues a bulk email to learners named by id (see {@link UnifiedSendLearners}). */
export async function sendToLearners(
    request: UnifiedSendLearnersRequest
): Promise<UnifiedSendResponse> {
    const response = await authenticatedAxiosInstance.post<UnifiedSendResponse>(
        UNIFIED_SEND_BASE,
        request
    );
    return response.data;
}

/**
 * Ask what the provider actually did with messages already sent.
 *
 * Sending returns as soon as WhatsApp accepts the message, and acceptance is not delivery: a message
 * accepted at 06:51:47 is regularly rejected at 06:51:48 (131042 payment issue, 131049 marketing
 * cap, 131026 undeliverable). Anything that shows the user an outcome should send, then poll this.
 */
export async function getDeliveryStatus(messageIds: string[]): Promise<DeliveryStatus[]> {
    if (messageIds.length === 0) return [];
    // Comma-joined, not an array param: axios serialises arrays as `messageIds[]=`, and the raw
    // brackets make the ingress reject the request with a 400 before it reaches the service.
    // Spring splits a comma-separated value into List<String> on its own.
    const response = await authenticatedAxiosInstance.get<DeliveryStatus[]>(
        `${UNIFIED_SEND_BASE}/delivery-status`,
        { params: { messageIds: messageIds.join(',') } }
    );
    return response.data;
}

/** The institute's unfinished bulk email sends, and those finished in the last half hour. */
export async function getRecentBulkSends(instituteId: string): Promise<BulkSendProgress[]> {
    const response = await authenticatedAxiosInstance.get<BulkSendProgress[]>(
        `${UNIFIED_SEND_BASE}/progress`,
        { params: { instituteId } }
    );
    return response.data;
}

/**
 * Poll batch status for async sends (>100 recipients).
 */
export async function getBatchStatus(
    batchId: string
): Promise<UnifiedSendResponse> {
    const response = await authenticatedAxiosInstance.get<UnifiedSendResponse>(
        `${UNIFIED_SEND_BASE}/${batchId}/status`
    );
    return response.data;
}

/**
 * Poll until batch completes. Returns final status.
 * Polls every 2 seconds, max 60 attempts (2 minutes).
 */
export async function waitForBatchCompletion(
    batchId: string,
    onProgress?: (status: UnifiedSendResponse) => void,
    maxAttempts = 60
): Promise<UnifiedSendResponse> {
    for (let i = 0; i < maxAttempts; i++) {
        const status = await getBatchStatus(batchId);
        onProgress?.(status);

        if (status.status !== 'PROCESSING') {
            return status;
        }

        await new Promise((resolve) => setTimeout(resolve, 2000));
    }

    throw new Error('Batch processing timed out');
}

// ==================== Convenience Helpers ====================

/**
 * Send WhatsApp template to multiple recipients.
 */
export function sendWhatsAppTemplate(
    instituteId: string,
    templateName: string,
    recipients: UnifiedSendRecipient[],
    options?: Partial<UnifiedSendOptions>
): Promise<UnifiedSendResponse> {
    return sendNotification({
        instituteId,
        channel: 'WHATSAPP',
        templateName,
        languageCode: 'en',
        recipients,
        options: options as UnifiedSendOptions,
    });
}

/**
 * Send email to multiple recipients.
 */
export function sendBulkEmail(
    instituteId: string,
    subject: string,
    body: string,
    recipients: UnifiedSendRecipient[],
    options?: Partial<UnifiedSendOptions>
): Promise<UnifiedSendResponse> {
    return sendNotification({
        instituteId,
        channel: 'EMAIL',
        recipients,
        options: {
            emailSubject: subject,
            emailBody: body,
            ...options,
        } as UnifiedSendOptions,
    });
}

/**
 * Sending one bulk email to thousands of recipients in parts.
 *
 * One request with every recipient (63,000+ with their personalisation) is tens of MB: slow to
 * upload, stored by the server as one row and read back whole. Instead the recipients go in parts
 * of SEND_PART_SIZE, one after another, all with the same options.sourceId. The server treats them
 * as one send: it checks credits for the whole send on the first part, takes turns between sends,
 * and reports progress and time left for the send as a whole.
 */
import {
    sendNotification,
    sendToLearners,
    type UnifiedSendLearnersRequest,
    type UnifiedSendRecipient,
    type UnifiedSendRequest,
    type UnifiedSendResponse,
} from './unified-send-service';

/** Recipients per request when a bulk email goes out in parts. */
export const SEND_PART_SIZE = 1000;

/** Sources the server paces as admin blasts and follows as one send by options.sourceId. */
const BLAST_SOURCES = new Set(['STUDENT_MANAGEMENT_BULK_EMAIL', 'AUDIENCE']);

export const isBlastSource = (source?: string) => !!source && BLAST_SOURCES.has(source);

/**
 * The id a send is followed by. A blast gets a fresh one each time: some screens pass a fixed label
 * (e.g. "enroll-requests"), which would merge every send from that screen into one.
 */
export function sendIdFor(source: string | undefined, callerSourceId: string | undefined): string {
    if (isBlastSource(source) || !callerSourceId) return crypto.randomUUID();
    return callerSourceId;
}

/**
 * Drops only an exact repeat: same address (ignoring case) and same personalisation, the rule the
 * server applies inside one part. Needed here because a repeat can land in a different part.
 */
export function dedupeRecipients(recipients: UnifiedSendRecipient[]): UnifiedSendRecipient[] {
    const seen = new Set<string>();
    return recipients.filter((recipient) => {
        const email = recipient.email?.trim().toLowerCase();
        if (!email) return true;
        const variables = Object.entries(recipient.variables ?? {}).sort(([a], [b]) =>
            a.localeCompare(b)
        );
        const key = `${email}|${JSON.stringify(variables)}`;
        if (seen.has(key)) return false;
        seen.add(key);
        return true;
    });
}

export function splitIntoParts<T>(items: T[], size = SEND_PART_SIZE): T[][] {
    const parts: T[][] = [];
    for (let i = 0; i < items.length; i += size) parts.push(items.slice(i, i + size));
    return parts;
}

export interface QueuedInParts {
    /** Recipients queued on the server. */
    queued: number;
    total: number;
    /** The first part was refused for lack of credits: nothing was queued. */
    refused?: UnifiedSendResponse;
    /** Why queuing stopped before the last part, when it did. */
    stoppedBecause?: string;
}

/**
 * Queues every part in turn. Throws only if the first part fails, so the caller's usual "could not
 * confirm" handling applies; after that a failure stops queuing and is reported, never retried — a
 * lost response does not mean the part was not queued, and resending could email people twice.
 */
export async function queueInParts(
    request: UnifiedSendRequest,
    onProgress?: (queued: number, total: number) => void
): Promise<QueuedInParts> {
    const total = request.recipients.length;
    return queueEachPart(
        splitIntoParts(request.recipients),
        total,
        (part) =>
            sendNotification({
                ...request,
                recipients: part,
                forceAsync: true,
                options: { ...request.options, plannedTotal: total },
            }),
        onProgress
    );
}

/**
 * Variables the server fills from each learner's own row when a bulk email names learners by id
 * (LearnerEmailVariables in notification-service). Every other variable on a recipient is the same
 * for all learners and is sent once, as sharedVariables.
 */
export const PER_LEARNER_VARIABLES = [
    'user_id',
    'full_name',
    'email',
    'mobile_number',
    'username',
    'created_at',
    'enrollment_number',
    'student_unique_link',
    'name',
    'student_name',
    'first_name',
    'last_name',
    'student_email',
    'student_phone',
    'student_id',
    'registration_date',
] as const;

/** One learner's variables without those that differ per learner: what every learner shares. */
export function sharedVariablesFrom(variables: Record<string, string>): Record<string, string> {
    const shared = { ...variables };
    PER_LEARNER_VARIABLES.forEach((key) => delete shared[key]);
    return shared;
}

/**
 * The format toLocaleDateString() uses in this browser, as a java.time pattern ("d/M/yyyy",
 * "MM/dd/yyyy", ...), so the server writes {{registration_date}} the way this browser would.
 * Undefined when the format cannot be written that way (e.g. non-Latin digits).
 */
export function localDatePattern(): string | undefined {
    try {
        // 5 January 2001: single-digit day and month show whether they are zero-padded.
        const parts = new Intl.DateTimeFormat().formatToParts(new Date(2001, 0, 5));
        let pattern = '';
        for (const part of parts) {
            if (part.type === 'day' && (part.value === '5' || part.value === '05')) {
                pattern += part.value === '5' ? 'd' : 'dd';
            } else if (part.type === 'month' && (part.value === '1' || part.value === '01')) {
                pattern += part.value === '1' ? 'M' : 'MM';
            } else if (part.type === 'year' && (part.value === '2001' || part.value === '01')) {
                pattern += part.value === '2001' ? 'yyyy' : 'yy';
            } else if (part.type === 'literal') {
                pattern += `'${part.value.replace(/'/g, "''")}'`;
            } else {
                return undefined;
            }
        }
        return pattern || undefined;
    } catch {
        return undefined;
    }
}

/** Learner ids per request when a bulk email names learners by id (the server takes up to 10,000). */
export const LEARNER_PART_SIZE = 5000;

/**
 * Queues a bulk email that names learners by id, in parts of LEARNER_PART_SIZE under one sourceId.
 * Each part is small (ids only), so even 80,000 learners are queued in a few seconds; the server
 * reads each learner's row and fills their variables as it sends. Same failure rules as queueInParts.
 */
export async function queueLearnersInParts(
    request: UnifiedSendLearnersRequest,
    onProgress?: (queued: number, total: number) => void
): Promise<QueuedInParts> {
    const total = request.learners.userIds.length;
    return queueEachPart(
        splitIntoParts(request.learners.userIds, LEARNER_PART_SIZE),
        total,
        (part) =>
            sendToLearners({
                ...request,
                forceAsync: true,
                learners: { ...request.learners, userIds: part },
                options: { ...request.options, plannedTotal: total },
            }),
        onProgress
    );
}

async function queueEachPart<T>(
    parts: T[][],
    total: number,
    sendPart: (part: T[]) => Promise<UnifiedSendResponse>,
    onProgress?: (queued: number, total: number) => void
): Promise<QueuedInParts> {
    let queued = 0;

    // Closing the tab mid-way would leave the rest unqueued.
    const keepOpen = (event: BeforeUnloadEvent) => {
        event.preventDefault();
        event.returnValue = '';
    };
    window.addEventListener('beforeunload', keepOpen);
    try {
        for (let i = 0; i < parts.length; i++) {
            const part = parts[i] ?? [];
            let response: UnifiedSendResponse;
            try {
                response = await sendPart(part);
            } catch (error) {
                if (i === 0) throw error;
                return {
                    queued,
                    total,
                    stoppedBecause: error instanceof Error ? error.message : 'Network error',
                };
            }
            if (response.status === 'INSUFFICIENT_CREDITS') {
                if (i === 0) return { queued: 0, total, refused: response };
                return { queued, total, stoppedBecause: 'Not enough credits for the rest' };
            }
            queued += part.length;
            onProgress?.(queued, total);
        }
        return { queued, total };
    } finally {
        window.removeEventListener('beforeunload', keepOpen);
    }
}

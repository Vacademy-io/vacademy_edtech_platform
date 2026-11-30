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
    const parts = splitIntoParts(request.recipients);
    const total = request.recipients.length;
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
                response = await sendNotification({
                    ...request,
                    recipients: part,
                    forceAsync: true,
                    options: { ...request.options, plannedTotal: total },
                });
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

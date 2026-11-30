import { afterEach, describe, expect, it, vi } from 'vitest';

vi.mock('./unified-send-service', () => ({
    sendNotification: vi.fn(),
}));

import { sendNotification } from './unified-send-service';
import {
    SEND_PART_SIZE,
    dedupeRecipients,
    queueInParts,
    sendIdFor,
    splitIntoParts,
} from './bulk-email-parts';

const send = vi.mocked(sendNotification);

const people = (n: number) =>
    Array.from({ length: n }, (_, i) => ({ email: `u${i}@x.com`, variables: { name: `U${i}` } }));

const request = (n: number) => ({
    instituteId: 'inst',
    channel: 'EMAIL' as const,
    recipients: people(n),
    forceAsync: true,
    options: { source: 'STUDENT_MANAGEMENT_BULK_EMAIL', sourceId: 'send-1' },
});

afterEach(() => {
    send.mockReset();
});

describe('bulk email in parts', () => {
    it('queues a large send in parts that share one send id and the whole planned total', async () => {
        send.mockResolvedValue({ total: 0, accepted: 0, failed: 0, status: 'PROCESSING', batchId: 'b' });
        const progress: number[] = [];

        const outcome = await queueInParts(request(2_500), (queued) => progress.push(queued));

        expect(outcome).toEqual({ queued: 2_500, total: 2_500 });
        expect(send).toHaveBeenCalledTimes(3);
        expect(send.mock.calls.map(([r]) => r.recipients.length)).toEqual([SEND_PART_SIZE, SEND_PART_SIZE, 500]);
        for (const [r] of send.mock.calls) {
            expect(r.options?.sourceId).toBe('send-1');
            expect(r.options?.plannedTotal).toBe(2_500);
            expect(r.forceAsync).toBe(true);
        }
        expect(progress).toEqual([1_000, 2_000, 2_500]);
    });

    it('stops before anything is queued when the whole send cannot be paid for', async () => {
        send.mockResolvedValueOnce({ total: 2_500, accepted: 0, failed: 2_500, status: 'INSUFFICIENT_CREDITS' });

        const outcome = await queueInParts(request(2_500));

        expect(outcome.queued).toBe(0);
        expect(outcome.refused?.status).toBe('INSUFFICIENT_CREDITS');
        expect(send).toHaveBeenCalledTimes(1);
    });

    it('reports how far it got when a later part fails, and never retries it', async () => {
        send.mockResolvedValueOnce({ total: 0, accepted: 0, failed: 0, status: 'PROCESSING' })
            .mockRejectedValueOnce(new Error('Network Error'));

        const outcome = await queueInParts(request(2_500));

        expect(outcome).toMatchObject({ queued: 1_000, total: 2_500, stoppedBecause: 'Network Error' });
        expect(send).toHaveBeenCalledTimes(2);
    });

    it('lets a failed first part reach the caller, which cannot tell whether it was queued', async () => {
        send.mockRejectedValueOnce(new Error('timeout'));
        await expect(queueInParts(request(2_500))).rejects.toThrow('timeout');
    });

    it('drops only exact repeats, so siblings sharing an address still get their own mail', () => {
        const unique = dedupeRecipients([
            { email: 'Parent@x.com', variables: { name: 'Asha' } },
            { email: 'parent@X.com', variables: { name: 'Ravi' } },
            { email: ' parent@x.com ', variables: { name: 'Asha' } },
            { email: '', variables: { name: 'NoAddress' } },
            { email: '', variables: { name: 'NoAddress' } },
        ]);
        expect(unique.map((r) => r.variables?.name)).toEqual(['Asha', 'Ravi', 'NoAddress', 'NoAddress']);
    });

    it('gives every blast its own id, even when the screen passes a fixed label', () => {
        const a = sendIdFor('STUDENT_MANAGEMENT_BULK_EMAIL', 'enroll-requests');
        const b = sendIdFor('STUDENT_MANAGEMENT_BULK_EMAIL', 'enroll-requests');
        expect(a).not.toBe('enroll-requests');
        expect(a).not.toBe(b);
        expect(sendIdFor('ENGAGEMENT_ENGINE', 'action-7')).toBe('action-7');
    });

    it('splits into parts of the given size', () => {
        expect(splitIntoParts([1, 2, 3, 4, 5], 2)).toEqual([[1, 2], [3, 4], [5]]);
        expect(splitIntoParts([], 2)).toEqual([]);
    });
});

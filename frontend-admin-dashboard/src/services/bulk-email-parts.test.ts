import { afterEach, describe, expect, it, vi } from 'vitest';

vi.mock('./unified-send-service', () => ({
    sendNotification: vi.fn(),
    sendToLearners: vi.fn(),
}));

import { sendNotification, sendToLearners } from './unified-send-service';
import {
    LEARNER_PART_SIZE,
    PER_LEARNER_VARIABLES,
    SEND_PART_SIZE,
    dedupeRecipients,
    localDatePattern,
    queueInParts,
    queueLearnersInParts,
    sendIdFor,
    sharedVariablesFrom,
    splitIntoParts,
} from './bulk-email-parts';

const send = vi.mocked(sendNotification);
const sendLearners = vi.mocked(sendToLearners);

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
    sendLearners.mockReset();
    vi.restoreAllMocks();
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

describe('bulk email naming learners by id', () => {
    const learnersRequest = (n: number) => ({
        instituteId: 'inst',
        channel: 'EMAIL' as const,
        options: { source: 'STUDENT_MANAGEMENT_BULK_EMAIL', sourceId: 'send-1' },
        learners: {
            userIds: Array.from({ length: n }, (_, i) => `u${i}`),
            sharedVariables: { institute_name: 'X' },
            minimalVariables: false,
            studentLinkBase: 'https://admin.example.com',
            datePattern: 'd/M/yyyy',
            timeZone: 'Asia/Kolkata',
        },
    });

    it('queues ids in parts under one send id, each part carrying the shared variables', async () => {
        sendLearners.mockResolvedValue({ total: 0, accepted: 0, failed: 0, status: 'PROCESSING' });
        const progress: number[] = [];

        const outcome = await queueLearnersInParts(learnersRequest(12_000), (queued) =>
            progress.push(queued)
        );

        expect(outcome).toEqual({ queued: 12_000, total: 12_000 });
        expect(sendLearners.mock.calls.map(([r]) => r.learners.userIds.length)).toEqual([
            LEARNER_PART_SIZE,
            LEARNER_PART_SIZE,
            2_000,
        ]);
        for (const [r] of sendLearners.mock.calls) {
            expect(r.options?.sourceId).toBe('send-1');
            expect(r.options?.plannedTotal).toBe(12_000);
            expect(r.forceAsync).toBe(true);
            expect(r.learners.sharedVariables).toEqual({ institute_name: 'X' });
            expect(r).not.toHaveProperty('recipients');
        }
        expect(sendLearners.mock.calls[1]?.[0].learners.userIds[0]).toBe('u5000');
        expect(progress).toEqual([5_000, 10_000, 12_000]);
        expect(send).not.toHaveBeenCalled();
    });

    it('follows the same rules as recipients when credits run short or a part fails', async () => {
        sendLearners.mockResolvedValueOnce({
            total: 12_000,
            accepted: 0,
            failed: 12_000,
            status: 'INSUFFICIENT_CREDITS',
        });
        expect((await queueLearnersInParts(learnersRequest(12_000))).refused?.status).toBe(
            'INSUFFICIENT_CREDITS'
        );
        expect(sendLearners).toHaveBeenCalledTimes(1);

        sendLearners.mockReset();
        sendLearners
            .mockResolvedValueOnce({ total: 0, accepted: 0, failed: 0, status: 'PROCESSING' })
            .mockRejectedValueOnce(new Error('Network Error'));
        expect(await queueLearnersInParts(learnersRequest(12_000))).toMatchObject({
            queued: 5_000,
            total: 12_000,
            stoppedBecause: 'Network Error',
        });
    });

    it('sends once only what every learner shares', () => {
        const oneLearner: Record<string, string> = {
            institute_name: 'X',
            current_date: '30/11/2026',
            attendance_percentage: '0',
        };
        PER_LEARNER_VARIABLES.forEach((key) => (oneLearner[key] = `${key}-value`));

        expect(sharedVariablesFrom(oneLearner)).toEqual({
            institute_name: 'X',
            current_date: '30/11/2026',
            attendance_percentage: '0',
        });
    });

    const formatParts = (parts: Intl.DateTimeFormatPart[]) =>
        vi
            .spyOn(Intl, 'DateTimeFormat')
            // A function, not an arrow: the code calls it with `new`.
            .mockImplementation(function () {
                return { formatToParts: () => parts } as unknown as Intl.DateTimeFormat;
            });

    it("writes this browser's date format as a java.time pattern", () => {
        formatParts([
            { type: 'day', value: '05' },
            { type: 'literal', value: '/' },
            { type: 'month', value: '01' },
            { type: 'literal', value: '/' },
            { type: 'year', value: '2001' },
        ]);
        expect(localDatePattern()).toBe("dd'/'MM'/'yyyy");

        formatParts([
            { type: 'month', value: '1' },
            { type: 'literal', value: '/' },
            { type: 'day', value: '5' },
            { type: 'literal', value: '/' },
            { type: 'year', value: '2001' },
        ]);
        expect(localDatePattern()).toBe("M'/'d'/'yyyy");
    });

    it('gives no pattern for a format it cannot write, such as non-Latin digits', () => {
        formatParts([
            { type: 'day', value: '٥' },
            { type: 'literal', value: '/' },
            { type: 'month', value: '١' },
            { type: 'literal', value: '/' },
            { type: 'year', value: '٢٠٠١' },
        ]);
        expect(localDatePattern()).toBeUndefined();
    });
});

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('./unified-send-service', () => ({
    sendNotification: vi.fn(),
    sendToLearners: vi.fn(),
    waitForBatchCompletion: vi.fn(),
    insufficientCreditsMessage: vi.fn(() => 'no credits'),
    BLOCKED_NO_CREDITS_LABEL: 'held back',
}));
vi.mock('@/utils/template-validation', () => ({
    validateTemplateVariables: vi.fn(async () => ({
        canSend: true,
        missingVariables: [],
        availableVariables: {},
        warnings: [],
    })),
}));
vi.mock('@/utils/template-variable-mapper', () => ({
    mapTemplateVariables: (text: string) => text,
}));
vi.mock('@/utils/page-context-detector', () => ({
    detectCurrentPageContext: () => 'student-management',
}));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst' }));
vi.mock('@/lib/auth/sessionUtility', () => ({ getTokenFromCookie: () => 'token' }));
vi.mock('@/components/shared/bulk-send/bulk-send-watch', () => ({ watchBulkSend: vi.fn() }));
vi.mock('./studentDataEnrichmentService', () => ({
    studentDataEnrichmentService: {
        // As the real one: the learner's basic fields plus the cached institute details.
        enrichStudentData: vi.fn(async (students: Array<Record<string, string>>) =>
            students.map((s) => ({
                user_id: s.user_id,
                full_name: s.full_name,
                email: s.email,
                mobile_number: s.mobile_number,
                username: s.username,
                created_at: s.created_at,
                enrollment_number: s.user_id,
                student_unique_link: `https://admin.example.com/student/login?ref=${s.user_id}`,
                institute_name: 'Test Institute',
            }))
        ),
        getAvailableVariablesForContext: () => [],
    },
}));

import { sendNotification, sendToLearners } from './unified-send-service';
import { watchBulkSend } from '@/components/shared/bulk-send/bulk-send-watch';
import { bulkEmailService } from './bulkEmailService';
import { PER_LEARNER_VARIABLES } from './bulk-email-parts';

const send = vi.mocked(sendNotification);
const sendLearners = vi.mocked(sendToLearners);

const learners = (n: number) =>
    Array.from({ length: n }, (_, i) => ({
        user_id: `u${i}`,
        full_name: `Learner ${i}`,
        email: `u${i}@example.com`,
        created_at: '2025-01-04T20:00:00.000+00:00',
    }));

const sendTo = (
    students: ReturnType<typeof learners>,
    studentsAreLearners: boolean,
    body = 'Hi {{name}}'
) =>
    bulkEmailService.sendBulkEmail({
        template: body,
        subject: 'News',
        students,
        context: 'student-management',
        notificationType: 'EMAIL',
        source: 'STUDENT_MANAGEMENT_BULK_EMAIL',
        sourceId: 'send-1',
        studentsAreLearners,
    });

beforeEach(() => {
    send.mockResolvedValue({
        total: 0,
        accepted: 0,
        failed: 0,
        status: 'PROCESSING',
        batchId: 'b',
    });
    sendLearners.mockResolvedValue({
        total: 0,
        accepted: 0,
        failed: 0,
        status: 'PROCESSING',
        batchId: 'b',
    });
});

afterEach(() => {
    vi.clearAllMocks();
});

describe('bulk email to learners named by id', () => {
    it('names more than one part of learners by id instead of listing every recipient', async () => {
        const result = await sendTo(learners(1_200), true);

        expect(send).not.toHaveBeenCalled();
        expect(sendLearners).toHaveBeenCalledTimes(1);
        const [request] = sendLearners.mock.calls[0]!;
        expect(request.learners.userIds).toHaveLength(1_200);
        expect(request.learners.userIds[0]).toBe('u0');
        expect(request.learners.minimalVariables).toBe(false);
        expect(request.learners.studentLinkBase).toBe(window.location.origin);
        expect(request.learners.sharedVariables).toMatchObject({
            institute_name: 'Test Institute',
        });
        for (const key of PER_LEARNER_VARIABLES) {
            expect(request.learners.sharedVariables).not.toHaveProperty(key);
        }
        expect(request.options).toMatchObject({
            emailSubject: 'News',
            emailBody: 'Hi {{name}}',
            source: 'STUDENT_MANAGEMENT_BULK_EMAIL',
            commercialBulk: true,
        });
        expect(vi.mocked(watchBulkSend)).toHaveBeenCalledWith('inst', expect.any(String), 1_200);
        expect(result).toMatchObject({ success: true, inProgress: true, processedStudents: 1_200 });
    });

    it('marks a message without variables so each learner gets only name and email', async () => {
        await sendTo(learners(1_200), true, 'Classes are closed tomorrow.');
        expect(sendLearners.mock.calls[0]?.[0].learners).toMatchObject({
            minimalVariables: true,
            sharedVariables: {},
        });
    });

    it('keeps listing recipients for other screens and for sends of one part', async () => {
        await sendTo(learners(1_200), false);
        expect(sendLearners).not.toHaveBeenCalled();
        expect(send.mock.calls.map(([r]) => r.recipients.length)).toEqual([1_000, 200]);

        send.mockClear();
        await sendTo(learners(300), true);
        expect(sendLearners).not.toHaveBeenCalled();
        expect(send).toHaveBeenCalledTimes(1);
        expect(send.mock.calls[0]?.[0].recipients).toHaveLength(300);
    });
});

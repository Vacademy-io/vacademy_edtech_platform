import { describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: {} }));
vi.mock('@/constants/urls', () => ({ ONBOARDING_STEP_INSTANCES_BASE: '/x' }));

import {
    examConfigPayload,
    examConfigProblem,
    interviewConfigPayload,
    interviewConfigProblem,
    readExamConfig,
    readInterviewConfig,
    readTaskConfig,
    taskConfigPayload,
    taskConfigProblem,
    feePlanToUse,
    feeTotal,
} from './step-work-types';

describe('exam step settings', () => {
    it('needs an assessment online but not in person', () => {
        expect(examConfigProblem(readExamConfig())).toBe('exam.problems.assessment');
        expect(examConfigProblem(readExamConfig({ mode: 'IN_PERSON' }))).toBeNull();
    });

    it('checks the pass mark and total marks', () => {
        const ok = readExamConfig({ mode: 'IN_PERSON', pass_percent: 40, max_marks: 50 });
        expect(examConfigProblem(ok)).toBeNull();
        expect(examConfigProblem({ ...ok, pass_percent: '101' })).toBe('exam.problems.pass');
        expect(examConfigProblem({ ...ok, max_marks: '0' })).toBe('exam.problems.max');
    });

    it('survives a save and a reopen, dropping what the other mode used', () => {
        const online = readExamConfig({
            mode: 'ONLINE',
            assessment_id: 'a',
            assessment_name: 'Test',
            pass_percent: 40,
        });
        expect(readExamConfig(examConfigPayload(online))).toEqual(online);
        expect(examConfigPayload({ ...online, mode: 'IN_PERSON' })).toMatchObject({
            assessment_id: null,
            assessment_name: null,
        });
    });
});

describe('interview step settings', () => {
    it('keeps an empty booking page as none and checks the score', () => {
        const config = readInterviewConfig({ max_score: 10, place: 'Office' });
        expect(interviewConfigProblem(config)).toBeNull();
        expect(interviewConfigPayload(config)).toMatchObject({
            booking_page_id: null,
            max_score: 10,
        });
        expect(interviewConfigProblem({ ...config, max_score: '1001' })).toBe(
            'interview.problems.score'
        );
    });
});

describe('task step settings', () => {
    it('keeps item keys so ticks survive a rename', () => {
        const config = readTaskConfig({ checklist: [{ key: 'k', label: ' Bus ' }] });
        expect(taskConfigPayload(config).checklist).toEqual([{ key: 'k', label: 'Bus' }]);
        expect(taskConfigProblem(config)).toBeNull();
        expect(taskConfigProblem(readTaskConfig({ checklist: [{ key: 'k', label: ' ' }] }))).toBe(
            'task.problems.item'
        );
    });
});

describe('feePlanToUse', () => {
    const plan = (id: string) => ({ id, name: id, total: 1000 });
    it('bills nothing when the batch has no plan', () => {
        expect(feePlanToUse([], '')).toBeNull();
        expect(feePlanToUse(undefined, 'a')).toBeNull();
    });
    it('uses the only plan without asking', () => {
        expect(feePlanToUse([plan('a')], '')).toBe('a');
    });
    it('waits for a choice when there are several, and ignores one from another batch', () => {
        expect(feePlanToUse([plan('a'), plan('b')], '')).toBeNull();
        expect(feePlanToUse([plan('a'), plan('b')], 'b')).toBe('b');
        expect(feePlanToUse([plan('a'), plan('b')], 'zzz')).toBeNull();
    });
});

describe('feeTotal', () => {
    const plan = {
        id: 'p',
        name: 'Class 11',
        total: 60000,
        options: [
            { id: 'bus', name: 'Transport', total: 12000 },
            { id: 'hostel', name: 'Hostel', total: 40000 },
        ],
    };
    it('bills only the plan when nothing optional is taken', () => {
        expect(feeTotal(plan, [])).toBe(60000);
        expect(feeTotal(undefined, ['bus'])).toBe(0);
    });
    it('adds the optional parts that are ticked, and no others', () => {
        expect(feeTotal(plan, ['bus'])).toBe(72000);
        expect(feeTotal(plan, ['bus', 'hostel', 'unknown'])).toBe(112000);
        expect(feeTotal({ id: 'q', name: 'Plain', total: 5000 }, ['bus'])).toBe(5000);
    });
});

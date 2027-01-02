import { describe, expect, it } from 'vitest';
import type { TFunction } from 'i18next';
import type { AbsenceFollowup } from '@/services/absence-followup';
import {
    countByStatus,
    followupsCsv,
    matchesFollowupSearch,
    sortFollowups,
    stageChips,
} from './absence-followups';

const row = (p: Partial<AbsenceFollowup>): AbsenceFollowup => ({
    id: 'id',
    user_id: 'u',
    learner_name: 'Asha',
    mobile: '+919999',
    email: null,
    package_session_id: 'ps',
    batch: 'Bharatanatyam · Level 1',
    stage: 'UL1',
    first_class: false,
    missed_count: 1,
    missed_dates: ['2026-12-19'],
    started_on: '2026-12-19',
    days: 2,
    status: 'OPEN',
    closed_reason: null,
    last_feedback: null,
    last_feedback_at: null,
    last_feedback_by: null,
    feedback_log: [],
    risk_flagged: false,
    next_class_at: null,
    teachers: ['Neha'],
    ...p,
});

const t = ((key: string) => key) as unknown as TFunction;

describe('absence follow-ups page helpers', () => {
    it('searches name, mobile, batch and teacher', () => {
        expect(matchesFollowupSearch(row({}), 'asha')).toBe(true);
        expect(matchesFollowupSearch(row({}), '9999')).toBe(true);
        expect(matchesFollowupSearch(row({}), 'level 1')).toBe(true);
        expect(matchesFollowupSearch(row({}), 'neha')).toBe(true);
        expect(matchesFollowupSearch(row({}), 'ravi')).toBe(false);
    });

    it('sorts the most urgent stage first, then the soonest class', () => {
        const rows = [
            row({ id: 'a', stage: 'UL1' }),
            row({ id: 'b', stage: 'UL3', next_class_at: '2026-12-22T10:00:00Z' }),
            row({ id: 'c', stage: 'UL3', next_class_at: '2026-12-21T10:00:00Z' }),
            row({ id: 'd', stage: 'F1' }),
        ];
        expect(sortFollowups(rows).map((r) => r.id)).toEqual(['d', 'c', 'b', 'a']);
    });

    it('lists stage chips and counts per status', () => {
        const rows = [
            row({ stage: 'UL2' }),
            row({ stage: 'UL2', status: 'DONE' }),
            row({ stage: 'F1' }),
        ];
        expect(stageChips(rows)).toEqual(['F1', 'UL2']);
        expect(countByStatus(rows)).toEqual({ OPEN: 2, DONE: 1, CLOSED: 0 });
    });

    it('writes a CSV row per follow-up, quoting commas', () => {
        const csv = followupsCsv(t, [row({ teachers: ['Neha', 'Ravi'] })]).split('\n');
        expect(csv).toHaveLength(2);
        expect(csv[1]).toContain('"Neha, Ravi"');
        expect(csv[1]).toContain('UL1');
    });
});

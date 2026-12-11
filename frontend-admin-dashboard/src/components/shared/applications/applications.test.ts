import { describe, expect, it } from 'vitest';
import { nextInLine } from '@/routes/admissions/applications/-components/next-in-line';
import {
    readEnrolConfig,
    readSelectionConfig,
    selectionConfigPayload,
    selectionConfigProblem,
} from '@/routes/audience-manager/onboarding/-services/step-work-types';
import { canDecideOn, seatsLeft, type Decision, type MeritRow } from './applications';

const row = (id: string, decision: Decision = 'PENDING', ready = true) =>
    ({ application_id: id, decision, ready }) as MeritRow;

describe('who is next for a seat', () => {
    const rows = [
        row('a', 'ACCEPTED'),
        row('b', 'OFFERED'),
        row('c'),
        row('d', 'NOT_SELECTED'),
        row('e', 'WAITLISTED'),
        row('f', 'PENDING', false),
        row('g'),
    ];

    it('takes the best people still waiting, up to the seats left', () => {
        expect(nextInLine(rows, 2)).toEqual(['c', 'e']);
        expect(nextInLine(rows, 10)).toEqual(['c', 'e', 'g']);
    });

    it('proposes nobody when seats are unknown, full or over', () => {
        expect(nextInLine(rows, null)).toEqual([]);
        expect(nextInLine(rows, 0)).toEqual([]);
        expect(nextInLine(rows, -1)).toEqual([]);
    });

    it('counts offers and acceptances against the seats', () => {
        expect(seatsLeft({ seats: 10, offered: 3, accepted: 4 })).toBe(3);
        expect(seatsLeft({ seats: 2, offered: 3, accepted: 0 })).toBe(-1);
        expect(seatsLeft({ seats: null, offered: 3, accepted: 4 })).toBeNull();
    });

    it('leaves answered choices alone, but a refusal can be reversed', () => {
        expect(canDecideOn({ decision: 'ACCEPTED' })).toBe(false);
        expect(canDecideOn({ decision: 'ENROLLED' })).toBe(false);
        expect(canDecideOn({ decision: 'DECLINED' })).toBe(true);
        expect(canDecideOn({ decision: 'NOT_SELECTED' })).toBe(true);
    });
});

describe('offer and enrolment step settings', () => {
    it('gives a new offer step a week, and keeps "no limit" on a saved one', () => {
        expect(readSelectionConfig().offer_valid_days).toBe('7');
        expect(readSelectionConfig({ offer_valid_days: null }).offer_valid_days).toBe('');
        expect(selectionConfigPayload({ offer_valid_days: ' ', offer_message: ' Hi ' })).toEqual({
            offer_valid_days: null,
            offer_message: 'Hi',
        });
    });

    it('refuses days outside 1 to 365', () => {
        const problem = (offer_valid_days: string) =>
            selectionConfigProblem({ offer_valid_days, offer_message: '' });
        expect(problem('')).toBeNull();
        expect(problem('365')).toBeNull();
        for (const bad of ['0', '366', '2.5', '-1', 'x']) expect(problem(bad)).not.toBeNull();
    });

    it('enrols by itself unless it was switched off', () => {
        expect(readEnrolConfig().auto).toBe(true);
        expect(readEnrolConfig({ auto: false }).auto).toBe(false);
    });
});

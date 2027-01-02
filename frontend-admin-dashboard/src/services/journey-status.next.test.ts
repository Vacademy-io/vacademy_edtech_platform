import { describe, expect, it } from 'vitest';
import { canMoveJourneyStatus } from './journey-status';

describe('canMoveJourneyStatus', () => {
    const settings = {
        next_statuses: { suspended: ['re_entry'], at_risk: [] as string[] },
    };
    it('allows everything while no choices are saved', () => {
        expect(canMoveJourneyStatus({}, 'suspended', 'learning')).toBe(true);
        expect(canMoveJourneyStatus(settings, 'learning', 'suspended')).toBe(true);
        expect(canMoveJourneyStatus(settings, 'at_risk', 'learning')).toBe(true);
    });
    it('allows only the chosen statuses, and the same status', () => {
        expect(canMoveJourneyStatus(settings, 'suspended', 're_entry')).toBe(true);
        expect(canMoveJourneyStatus(settings, 'suspended', 'learning')).toBe(false);
        expect(canMoveJourneyStatus(settings, 'suspended', 'suspended')).toBe(true);
    });
});

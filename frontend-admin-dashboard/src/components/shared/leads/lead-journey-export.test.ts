import { describe, expect, it } from 'vitest';
import {
    formatCommentsForExport,
    formatOtherActivityForExport,
    type JourneyEvent,
} from './lead-journey-export';

const event = (over: Partial<JourneyEvent>): JourneyEvent => ({
    id: Math.random().toString(),
    category: 'ACTIVITY',
    created_at: '2026-12-01T05:00:00Z',
    ...over,
});

describe('comments are kept apart from other activity', () => {
    const journey = [
        event({ category: 'JOURNEY', action_type: 'STATUS_CHANGED', title: 'Status changed' }),
        event({
            action_type: 'NOTE',
            title: 'Note',
            description: '<p>Wants the fee structure</p>',
            actor_name: 'Meera',
        }),
        event({ action_type: 'CALL_MADE', title: 'Call made', description: 'NO_ANSWER' }),
        event({
            action_type: 'FOLLOWUP_CLOSED',
            title: 'Follow-up closed',
            description: 'Will visit on Monday',
        }),
    ];

    it('puts only what people wrote under comments', () => {
        const lines = formatCommentsForExport(journey).split('\n');
        expect(lines).toHaveLength(2);
        expect(lines[0]).toContain('Wants the fee structure (Meera)');
        expect(lines[1]).toContain('Will visit on Monday');
    });

    it('puts the rest under other activity', () => {
        const text = formatOtherActivityForExport(journey);
        expect(text).toContain('Status changed');
        expect(text).toContain('Call made');
        expect(text).not.toContain('Wants the fee structure');
    });
});

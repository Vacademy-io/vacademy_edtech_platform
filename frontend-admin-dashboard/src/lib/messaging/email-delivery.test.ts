import { describe, expect, it } from 'vitest';
import type { EmailConfiguration } from '@/services/email-configuration-service';
import {
    DEFAULT_EMAIL_DELIVERY,
    parseCopyAddresses,
    senderNotes,
    withEmailDelivery,
} from './email-delivery';

const sender = (over: Partial<EmailConfiguration> = {}): EmailConfiguration => ({
    id: 'UTILITY_EMAIL',
    type: 'UTILITY_EMAIL',
    email: 'info@school.com',
    name: 'School',
    ...over,
});

describe('parseCopyAddresses', () => {
    it('splits, trims and de-duplicates, and reports what is not an address', () => {
        expect(parseCopyAddresses(' a@x.com; b@x.com, a@x.com, nope')).toEqual({
            emails: ['a@x.com', 'b@x.com'],
            invalid: ['nope'],
        });
    });
});

describe('senderNotes', () => {
    it('says nothing about an ordinary sender', () => {
        expect(senderNotes(sender())).toEqual([]);
        expect(senderNotes(sender({ verified: true, maxPerDay: 0 }))).toEqual([]);
    });

    it('warns when mail would come from another address, wait, or be skipped', () => {
        expect(senderNotes(sender({ verified: false }))).toHaveLength(1);
        expect(senderNotes(sender({ maxPerDay: 50, skipWeekends: true }))).toHaveLength(2);
        expect(senderNotes(sender({ type: 'MARKETING_EMAIL' }))).toHaveLength(1);
    });
});

describe('withEmailDelivery', () => {
    const nodes = [
        { node_type: 'TRIGGER', config: { a: 1 } },
        { node_type: 'SEND_EMAIL', config: { templateName: 'x' } },
    ];

    it('leaves the workflow as it was when nothing was chosen', () => {
        expect(withEmailDelivery(nodes, DEFAULT_EMAIL_DELIVERY)).toBe(nodes);
    });

    it('sets the sender and copies on email steps only', () => {
        const out = withEmailDelivery(nodes, {
            emailType: 'Teacher Email',
            cc: ['a@x.com'],
            ccMode: 'CC',
        });
        expect(out[0]).toEqual(nodes[0]);
        expect(out[1]?.config).toEqual({
            templateName: 'x',
            emailType: 'Teacher Email',
            cc: ['a@x.com'],
            ccMode: 'CC',
        });
    });
});

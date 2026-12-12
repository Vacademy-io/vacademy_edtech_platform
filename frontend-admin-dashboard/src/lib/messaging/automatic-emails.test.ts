import { describe, expect, it } from 'vitest';
import { AUTOMATIC_EMAILS } from './automatic-emails';
import { isLimitedSender } from './email-delivery';

describe('AUTOMATIC_EMAILS', () => {
    it('lists every message key once, so two rows never fight over one email', () => {
        const keys = AUTOMATIC_EMAILS.flatMap((email) => email.keys);
        expect(new Set(keys).size).toBe(keys.length);
    });
});

describe('isLimitedSender', () => {
    const base = { id: 'a', type: 'Accounts', email: 'a@x.com', name: 'A' };
    it('is true for anything that can delay or skip an email', () => {
        expect(isLimitedSender(base)).toBe(false);
        expect(isLimitedSender({ ...base, maxPerDay: 10 })).toBe(true);
        expect(isLimitedSender({ ...base, skipWeekends: true })).toBe(true);
        expect(isLimitedSender({ ...base, listUnsubscribe: true })).toBe(true);
        expect(isLimitedSender({ ...base, type: 'MARKETING_EMAIL' })).toBe(true);
    });
});

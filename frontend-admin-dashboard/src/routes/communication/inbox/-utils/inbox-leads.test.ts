import { describe, expect, it } from 'vitest';
import type { InboxLead, InboxLeads } from '@/routes/communication/inbox/-services/inbox-leads-api';
import { nextToMark, withTier } from '@/routes/communication/inbox/-utils/inbox-leads';

const lead = (phone: string, tier?: string, state: InboxLead['state'] = 'LEAD'): InboxLead => ({
    phone,
    state,
    entries:
        state === 'LEAD'
            ? [
                  {
                      response_id: `r-${phone}`,
                      user_id: `u-${phone}`,
                      audience_id: 'a',
                      lead_tier: tier,
                      opted_out: false,
                  },
              ]
            : undefined,
});
const byPhone = (...all: InboxLead[]): InboxLeads =>
    Object.fromEntries(all.map((l) => [l.phone, l]));

describe('nextToMark', () => {
    const leads = byPhone(
        lead('1'),
        lead('2'),
        lead('3', 'HOT'),
        lead('4', undefined, 'ASSIGNED_ELSEWHERE'),
        lead('5', undefined, 'NONE')
    );
    const phones = ['1', '2', '3', '4', '5'];

    it('goes down the list, past marked chats and other counsellors’ leads', () => {
        expect(nextToMark(phones, '1', leads)).toBe('2');
        expect(nextToMark(phones, '2', leads)).toBe('5');
    });

    it('comes back to the top for one that was skipped, never to the open chat', () => {
        expect(nextToMark(phones, '5', leads)).toBe('1');
        expect(nextToMark(['1', '3'], '1', leads)).toBeNull();
    });

    it('starts at the top when the open chat is not in the list', () => {
        expect(nextToMark(phones, null, leads)).toBe('1');
        expect(nextToMark(phones, '99', leads)).toBe('1');
    });

    it('does not guess about a chat whose lead has not loaded', () => {
        expect(nextToMark(['7'], null, leads)).toBeNull();
    });
});

describe('withTier', () => {
    it('marks every entry of that person and nobody else', () => {
        const next = withTier(byPhone(lead('1'), lead('2', 'COLD')), 'u-1', 'HOT');
        expect(next['1']?.entries?.[0]?.lead_tier).toBe('HOT');
        expect(next['2']?.entries?.[0]?.lead_tier).toBe('COLD');
    });
});

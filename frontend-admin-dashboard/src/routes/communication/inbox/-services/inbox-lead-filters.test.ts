import { beforeEach, describe, expect, it, vi } from 'vitest';
import { getConversations } from '@/routes/communication/inbox/-services/inbox-api';
import { getInboxLeads } from '@/routes/communication/inbox/-services/inbox-leads-api';
import {
    countLeadFilters,
    NO_LEAD_FILTERS,
    useInboxStore,
} from '@/routes/communication/inbox/-stores/inbox-store';

const { get, post } = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: { get, post } }));

describe('lead filters of the chat list', () => {
    beforeEach(() => {
        get.mockReset().mockResolvedValue({ data: [] });
        post.mockReset();
    });

    it('sends nothing extra when no filter is on', async () => {
        await getConversations('inst', 0, 30, 'ALL', NO_LEAD_FILTERS);
        expect(get.mock.calls[0]?.[1].params).toEqual({
            instituteId: 'inst',
            offset: 0,
            limit: 30,
        });
    });

    it('sends each filter that is on, together with the tab', async () => {
        await getConversations('inst', 0, 30, 'HANDED_OVER', {
            tiers: ['HOT', 'WARM'],
            notMarked: true,
            audienceIds: ['a'],
            statusKeys: ['NEW'],
            counsellorIds: ['c'],
            unassigned: true,
        });
        expect(get.mock.calls[0]?.[1].params).toMatchObject({
            filter: 'HANDED_OVER',
            leadTiers: 'HOT,WARM',
            leadNotMarked: true,
            leadAudienceIds: 'a',
            leadStatusKeys: 'NEW',
            leadCounsellorIds: 'c',
            leadUnassigned: true,
        });
    });

    it('starts the list again when a filter changes', () => {
        useInboxStore.setState({ conversationOffset: 60, leadFilters: NO_LEAD_FILTERS });
        useInboxStore.getState().setLeadFilters({ tiers: ['HOT'] });
        expect(useInboxStore.getState().conversationOffset).toBe(0);
        expect(countLeadFilters(useInboxStore.getState().leadFilters)).toBe(1);
    });

    it('asks for many chats in parts and joins the answers', async () => {
        post.mockImplementation(async (_url: string, body: { phones: string[] }) => ({
            data: body.phones.map((phone) => ({ phone, state: 'NONE' })),
        }));
        const phones = Array.from({ length: 150 }, (_, i) => `91900000${1000 + i}`);
        expect(Object.keys(await getInboxLeads('inst', phones))).toHaveLength(150);
        expect(post.mock.calls.map((c) => c[1].phones.length)).toEqual([100, 50]);
    });
});

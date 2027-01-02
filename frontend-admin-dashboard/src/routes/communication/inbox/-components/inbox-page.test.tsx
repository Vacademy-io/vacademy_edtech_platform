import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { InboxPage } from '@/routes/communication/inbox/-components/inbox-page';
import { NO_LEAD_FILTERS, useInboxStore } from '@/routes/communication/inbox/-stores/inbox-store';

const api = vi.hoisted(() => ({
    getConversations: vi.fn(),
    searchConversations: vi.fn(),
    getMessages: vi.fn(),
    getInboxLeads: vi.fn(),
}));
const panel = vi.hoisted(() => ({ next: () => {} }));

vi.mock('react-i18next', () => {
    const t = (key: string) => key;
    return {
        useTranslation: () => ({ t }),
        initReactI18next: { type: '3rdParty', init: () => {} },
    };
});
vi.mock('@tanstack/react-router', () => ({
    useNavigate: () => vi.fn(),
    useSearch: () => undefined,
}));
vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst' }));
vi.mock('@/components/ui/sidebar', () => ({
    SidebarProvider: (p: { children: React.ReactNode }) => <div>{p.children}</div>,
}));
vi.mock('@/routes/engagement-engines/dashboard/outcomes/-hooks/use-open-lead-profile', () => ({
    useOpenLeadProfile: () => vi.fn(),
}));
vi.mock(
    '@/routes/manage-students/students-list/-components/students-list/student-side-view/student-side-view',
    () => ({ StudentSidebar: () => null })
);
vi.mock('@/routes/communication/inbox/-services/inbox-api', () => api);
vi.mock('@/routes/communication/inbox/-services/inbox-leads-api', () => ({
    getInboxLeads: api.getInboxLeads,
    leadsNotOffered: () => false,
}));
vi.mock('@/routes/communication/inbox/-components/chat-panel', () => ({ ChatPanel: () => null }));
vi.mock('@/routes/communication/inbox/-components/lead-filters', () => ({
    LeadFilters: () => null,
}));
vi.mock('@/routes/communication/inbox/-components/lead-panel', () => ({
    LeadPanel: (p: { onNext: () => void }) => {
        panel.next = p.onNext;
        return null;
    },
}));
vi.mock('@/routes/communication/inbox/-components/conversation-list', () => ({
    ConversationList: () => (
        <div data-testid="chats">
            {useInboxStore((s) => s.conversations)
                .map((c) => c.phone)
                .join()}
        </div>
    ),
}));

const chats = (...phones: string[]) => phones.map((phone) => ({ phone }));
const store = () => useInboxStore.getState();
const shown = () => screen.getByTestId('chats').textContent;

describe('InboxPage', () => {
    beforeEach(() => {
        window.matchMedia = vi.fn().mockReturnValue({ matches: true });
        useInboxStore.setState({
            conversations: [],
            selectedPhone: null,
            searchQuery: '',
            filter: 'ALL',
            leadFilters: NO_LEAD_FILTERS,
        });
        api.getConversations.mockReset().mockResolvedValue(chats('1', '2'));
        api.searchConversations.mockReset().mockResolvedValue(chats('2'));
        api.getMessages.mockReset().mockResolvedValue([]);
        api.getInboxLeads
            .mockReset()
            .mockImplementation(async (_i: string, phones: string[]) =>
                Object.fromEntries(phones.map((phone) => [phone, { phone, state: 'NONE' }]))
            );
    });
    afterEach(cleanup);

    const open = async () => {
        render(
            <QueryClientProvider client={new QueryClient()}>
                <InboxPage />
            </QueryClientProvider>
        );
        await waitFor(() => expect(shown()).toBe('1,2'));
    };

    it('does not leave the old chats under a filter that failed', async () => {
        await open();
        api.getConversations.mockRejectedValue(new Error('502'));
        act(() => store().setLeadFilters({ tiers: ['HOT'] }));
        await waitFor(() => expect(shown()).toBe(''));
        expect(store().conversationsError).toBeTruthy();
    });

    it('ignores a slow answer for an earlier filter', async () => {
        await open();
        let answer: (v: unknown) => void = () => {};
        api.getConversations.mockReturnValueOnce(new Promise((resolve) => (answer = resolve)));
        act(() => store().setLeadFilters({ tiers: ['HOT'] }));
        api.getConversations.mockResolvedValue(chats('7'));
        act(() => store().setLeadFilters({ tiers: ['COLD'] }));
        await waitFor(() => expect(shown()).toBe('7'));
        await act(async () => answer(chats('9')));
        expect(shown()).toBe('7');
    });

    it('searches once for a word typed quickly', async () => {
        await open();
        for (const text of ['ri', 'riy', 'riya']) act(() => store().setSearchQuery(text));
        await waitFor(() => expect(shown()).toBe('2'));
        expect(api.searchConversations.mock.calls).toEqual([['inst', 'riya']]);
    });

    it('does not pull someone back to "next" after they opened another chat', async () => {
        await open();
        api.getInboxLeads.mockResolvedValue({});
        act(() => store().setLeadFilters({ audienceIds: ['a'] }));
        act(() => store().selectPhone('1'));
        // Nothing unmarked is known on screen, so the server is asked.
        useInboxStore.setState({ conversations: [] });
        let answer: (v: unknown) => void = () => {};
        await waitFor(() => expect(api.getMessages).toHaveBeenCalled());
        api.getConversations.mockReturnValueOnce(new Promise((resolve) => (answer = resolve)));
        api.getInboxLeads.mockResolvedValue({ '5': { phone: '5', state: 'NONE' } });
        await act(async () => panel.next());
        act(() => store().selectPhone('2'));
        await act(async () => answer(chats('5')));
        await act(async () => new Promise((r) => setTimeout(r, 20)));
        expect(store().selectedPhone).toBe('2');
        expect(store().leadFilters.notMarked).toBe(false);
    });
});

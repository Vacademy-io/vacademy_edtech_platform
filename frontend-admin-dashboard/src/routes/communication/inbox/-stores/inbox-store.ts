import { create } from 'zustand';
import {
    InboxConversation,
    InboxFilter,
    InboxLeadFilters,
    InboxMessage,
} from '../-services/inbox-api';
import type { ApiErrorInfo } from '../-utils/whatsapp-errors';

export const NO_LEAD_FILTERS: InboxLeadFilters = {
    tiers: [],
    notMarked: false,
    audienceIds: [],
    statusKeys: [],
    counsellorIds: [],
    unassigned: false,
};

/** How many of the lead filters are in use. */
export const countLeadFilters = (f: InboxLeadFilters): number =>
    f.tiers.length +
    f.audienceIds.length +
    f.statusKeys.length +
    f.counsellorIds.length +
    Number(f.notMarked) +
    Number(f.unassigned);

interface InboxState {
    conversations: InboxConversation[];
    selectedPhone: string | null;
    messages: InboxMessage[];
    searchQuery: string;
    /** UNANSWERED: they wrote last. HANDED_OVER: the bot stepped aside. FAILED: a send was refused. */
    filter: InboxFilter;
    leadFilters: InboxLeadFilters;
    isLoadingConversations: boolean;
    isLoadingMessages: boolean;
    /**
     * Why the last load failed, or null. Kept separately from the data so a failed background poll
     * can be reported without throwing away the conversations already on screen.
     */
    conversationsError: ApiErrorInfo | null;
    messagesError: ApiErrorInfo | null;
    hasMoreConversations: boolean;
    hasMoreMessages: boolean;
    conversationOffset: number;
    /** Bumped to ask the reply box to open its template picker (e.g. from the call dialog). */
    templatePickerRequests: number;
    requestTemplatePicker: () => void;

    setConversations: (conversations: InboxConversation[]) => void;
    appendConversations: (conversations: InboxConversation[]) => void;
    selectPhone: (phone: string | null) => void;
    setMessages: (messages: InboxMessage[]) => void;
    prependMessages: (messages: InboxMessage[]) => void;
    appendMessage: (message: InboxMessage) => void;
    setSearchQuery: (query: string) => void;
    setFilter: (filter: InboxFilter) => void;
    setLeadFilters: (patch: Partial<InboxLeadFilters>) => void;
    setIsLoadingConversations: (loading: boolean) => void;
    setIsLoadingMessages: (loading: boolean) => void;
    setConversationsError: (error: ApiErrorInfo | null) => void;
    setMessagesError: (error: ApiErrorInfo | null) => void;
    setHasMoreConversations: (hasMore: boolean) => void;
    setHasMoreMessages: (hasMore: boolean) => void;
    incrementOffset: () => void;
    resetOffset: () => void;

    // Update conversation's last message when a new message is sent/received
    updateConversationLastMessage: (phone: string, message: string, type: string) => void;
    /** Clear the "Unanswered" badge locally right after a reply, without waiting for a poll. */
    markConversationAnswered: (phone: string) => void;
}

export const useInboxStore = create<InboxState>((set) => ({
    conversations: [],
    selectedPhone: null,
    messages: [],
    searchQuery: '',
    filter: 'ALL',
    leadFilters: NO_LEAD_FILTERS,
    isLoadingConversations: false,
    isLoadingMessages: false,
    conversationsError: null,
    messagesError: null,
    hasMoreConversations: true,
    hasMoreMessages: true,
    conversationOffset: 0,
    templatePickerRequests: 0,
    requestTemplatePicker: () =>
        set((state) => ({ templatePickerRequests: state.templatePickerRequests + 1 })),

    setConversations: (conversations) => set({ conversations }),
    appendConversations: (newConvos) =>
        set((state) => {
            // Deduplicate by phone
            const existing = new Set(state.conversations.map((c) => c.phone));
            const unique = newConvos.filter((c) => !existing.has(c.phone));
            return { conversations: [...state.conversations, ...unique] };
        }),
    // Re-selecting the chat that is already open (a double-click, or a click on the highlighted
    // row) must leave it alone: messages only reload when the phone changes, so clearing them here
    // left the pane on "No messages in this conversation yet" until a manual refresh.
    selectPhone: (phone) =>
        set((state) =>
            state.selectedPhone === phone
                ? state
                : { selectedPhone: phone, messages: [], hasMoreMessages: true, messagesError: null }
        ),
    setMessages: (messages) => set({ messages }),
    prependMessages: (olderMessages) =>
        set((state) => ({ messages: [...olderMessages, ...state.messages] })),
    appendMessage: (message) => set((state) => ({ messages: [...state.messages, message] })),
    setSearchQuery: (query) => set({ searchQuery: query }),
    setFilter: (filter) => set({ filter, conversationOffset: 0, hasMoreConversations: true }),
    setLeadFilters: (patch) =>
        set((state) => ({
            leadFilters: { ...state.leadFilters, ...patch },
            conversationOffset: 0,
            hasMoreConversations: true,
        })),
    setIsLoadingConversations: (loading) => set({ isLoadingConversations: loading }),
    setIsLoadingMessages: (loading) => set({ isLoadingMessages: loading }),
    setConversationsError: (conversationsError) => set({ conversationsError }),
    setMessagesError: (messagesError) => set({ messagesError }),
    setHasMoreConversations: (hasMore) => set({ hasMoreConversations: hasMore }),
    setHasMoreMessages: (hasMore) => set({ hasMoreMessages: hasMore }),
    incrementOffset: () => set((state) => ({ conversationOffset: state.conversationOffset + 30 })),
    resetOffset: () => set({ conversationOffset: 0 }),

    updateConversationLastMessage: (phone, message, type) =>
        set((state) => ({
            conversations: state.conversations.map((c) =>
                c.phone === phone
                    ? {
                          ...c,
                          lastMessage: message.substring(0, 60),
                          lastMessageType: type,
                          lastMessageTime: new Date().toISOString(),
                          // A message we have only just handed to the provider has no verdict from
                          // WhatsApp yet, so the row shows one tick until the next poll brings one.
                          lastMessageStatus: undefined,
                          unreadCount: type === 'INCOMING' ? (c.unreadCount || 0) + 1 : 0,
                      }
                    : c
            ),
        })),

    markConversationAnswered: (phone) =>
        set((state) => ({
            conversations:
                // On these tabs an answered conversation no longer belongs in the list.
                state.filter === 'UNANSWERED' || state.filter === 'HANDED_OVER'
                    ? state.conversations.filter((c) => c.phone !== phone)
                    : state.conversations.map((c) =>
                          c.phone === phone
                              ? {
                                    ...c,
                                    awaitingReply: false,
                                    escalationId: undefined,
                                    escalationReason: undefined,
                                    escalationMessage: undefined,
                                }
                              : c
                      ),
        })),
}));

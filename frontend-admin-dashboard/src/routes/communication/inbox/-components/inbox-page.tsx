import { lazy, Suspense, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { useNavigate, useSearch } from '@tanstack/react-router';
import { getInstituteId } from '@/constants/helper';
import { SidebarProvider } from '@/components/ui/sidebar';
import { useOpenLeadProfile } from '@/routes/engagement-engines/dashboard/outcomes/-hooks/use-open-lead-profile';
import { useDebouncedValue } from '@/routes/erp/people/-hooks/use-debounced-value';
import { countLeadFilters, useInboxStore } from '../-stores/inbox-store';
import { getConversations, getMessages, searchConversations } from '../-services/inbox-api';
import { ConversationList } from './conversation-list';
import { ChatPanel } from './chat-panel';
import { LeadFilters } from './lead-filters';
import { LeadPanel } from './lead-panel';
import { inboxLeadsQuery, useInboxLead, useInboxLeads } from '../-hooks/use-inbox-leads';
import { mainEntry, nextToMark } from '../-utils/inbox-leads';
import type { InboxLeadEntry } from '../-services/inbox-leads-api';
import { describeApiError } from '../-utils/whatsapp-errors';
import { ArrowClockwise } from '@phosphor-icons/react';
import { shouldAdoptUrlPhone, urlSearchFor } from '../-utils/inbox-url-sync';
import { MyButton } from '@/components/design-system/button';
import { PageHeader } from '@/components/design-system/page-header';
import { StatusPill } from '@/components/design-system/status-chips';
import { PAGE_MARGIN_X } from '@/components/common/layout-container/page-margin';
import { cn } from '@/lib/utils';

const StudentSidebar = lazy(() =>
    import(
        '@/routes/manage-students/students-list/-components/students-list/student-side-view/student-side-view'
    ).then((m) => ({ default: m.StudentSidebar }))
);

const POLL_INTERVAL = 20000; // 20 seconds

/** The lead side sheet is this wide wherever it opens. A variable the sheet reads. */
const LEAD_SHEET_STYLE = { ['--sidebar-width' as string]: '565px' };

/** From this width up (Tailwind xl) the lead sits beside the chat; below it covers part of it. */
const hasRoomForLead = () => window.matchMedia('(min-width: 1280px)').matches;

export function InboxPage() {
    const { t } = useTranslation('communicationInboxPage');
    const { t: tLead } = useTranslation('communicationLeadPanel');
    const queryClient = useQueryClient();
    const instituteId = getInstituteId() || '';
    // The inbox is also embedded as a tab inside /communication/notification-hub, where the
    // /communication/inbox route is not active. Reading its search with `from` would throw
    // ("Could not find an active match ..."), so read it leniently. `undefined` also doubles as
    // the "we're embedded" signal: syncing the open conversation to `?phone=` only makes sense
    // when the inbox itself owns that parameter.
    const inboxSearch = useSearch({ from: '/communication/inbox/', shouldThrow: false });
    const isInboxRoute = inboxSearch !== undefined;
    const phoneInUrl = inboxSearch?.phone ?? null;
    const navigate = useNavigate({ from: '/communication/inbox/' });
    const {
        selectedPhone,
        searchQuery,
        filter,
        leadFilters,
        conversations,
        setConversations,
        appendConversations,
        setMessages,
        setIsLoadingConversations,
        setIsLoadingMessages,
        setHasMoreConversations,
        setHasMoreMessages,
        setConversationsError,
        setMessagesError,
        conversationOffset,
        incrementOffset,
        resetOffset,
    } = useInboxStore();

    const pollRef = useRef<ReturnType<typeof setInterval> | null>(null);
    const latestLoad = useRef(0);
    /** What the chats on screen were loaded for. */
    const shownView = useRef('');
    // Searching also asks the CRM for the name, so not on every key; an emptied box answers at once.
    const typed = useDebouncedValue(searchQuery);
    const searchText = searchQuery ? typed : '';
    const view = JSON.stringify([instituteId, searchText, filter, leadFilters]);
    const [isLeadOpen, setIsLeadOpen] = useState(hasRoomForLead);
    const [isFindingNext, setIsFindingNext] = useState(false);
    const [isProfileOpen, setIsProfileOpen] = useState(false);

    const phones = useMemo(() => conversations.map((c) => c.phone), [conversations]);
    const { leads, offered: leadsOffered } = useInboxLeads(instituteId, phones);
    const isLeadFiltered = countLeadFilters(leadFilters) > 0;
    // The panel's own query: it still names the open chat when a filter takes it off the list.
    const knownLead = selectedPhone ? leads[selectedPhone] : undefined;
    const openChat = useInboxLead(
        instituteId,
        leadsOffered === false ? '' : selectedPhone ?? '',
        knownLead
    );
    const openLead = (selectedPhone && openChat.data?.[selectedPhone]) || knownLead;

    // The open conversation and ?phone= are kept in step in both directions. URL -> store covers
    // the first paint after a refresh, a pasted link and the browser's back button; store -> URL
    // covers clicking a row. Replacing rather than pushing keeps a long browsing session from
    // burying the page the admin arrived from under fifty chat entries.
    const selectedFromUrl = phoneInUrl ?? null;

    useEffect(() => {
        // Embedded (notification-hub tab): there is no ?phone= parameter to adopt, and running
        // this would deselect whatever the store already has open.
        if (!isInboxRoute) return;
        if (shouldAdoptUrlPhone(selectedFromUrl, useInboxStore.getState().selectedPhone)) {
            useInboxStore.getState().selectPhone(selectedFromUrl);
        }
    }, [isInboxRoute, selectedFromUrl]);

    useEffect(() => {
        // Embedded (notification-hub tab): the inbox route isn't active, so there's no inbox URL
        // to write back to.
        if (!isInboxRoute) return;
        // Read the selection from the store, not from this render. The effect above runs first in
        // the same commit, so after a refresh with ?phone= the store is already correct while this
        // render's copy is still null — comparing against that stale value cleared the parameter,
        // which cleared the selection, which put the parameter back, and the chat flickered open
        // and shut for as long as the page was left alone. selectedPhone stays in the dependency
        // list because it is what makes this run when a row is clicked.
        const openPhone = useInboxStore.getState().selectedPhone ?? null;
        const search = urlSearchFor(openPhone, selectedFromUrl);
        if (search) {
            navigate({ search, replace: true });
        }
    }, [isInboxRoute, selectedPhone, selectedFromUrl, navigate]);

    const loadConversations = useCallback(
        async (reset = false) => {
            // Only the newest answer counts: a slow one for an earlier filter must not replace it.
            const load = ++latestLoad.current;
            setIsLoadingConversations(true);
            try {
                const offset = reset ? 0 : conversationOffset;
                if (reset) resetOffset();

                // Search spans every conversation regardless of the active filter — a name you type
                // should be findable whether or not it is currently waiting on a reply.
                const data = searchText
                    ? await searchConversations(instituteId, searchText)
                    : await getConversations(instituteId, offset, 30, filter, leadFilters);
                if (load !== latestLoad.current) return;

                shownView.current = view;
                if (reset || searchText) {
                    setConversations(data);
                } else {
                    appendConversations(data);
                }
                setHasMoreConversations(data.length >= 30);
                setConversationsError(null);
            } catch (err) {
                if (load !== latestLoad.current) return;
                console.error('Failed to load conversations', err);
                // The chats of the previous filter must not stay under the new one.
                if (shownView.current !== view) setConversations([]);
                // Shown in the list rather than swallowed: an inbox that silently renders "No
                // conversations yet" on a failed request reads as "nobody has ever written to us".
                setConversationsError(describeApiError(err, t('errors.conversationsFallback')));
            } finally {
                if (load === latestLoad.current) setIsLoadingConversations(false);
            }
        },
        [instituteId, searchText, filter, leadFilters, view, conversationOffset, t]
    );

    const loadMessages = useCallback(
        async (phone: string, cursor?: string) => {
            setIsLoadingMessages(true);
            try {
                const data = await getMessages(phone, instituteId, cursor);
                // Another chat was opened meanwhile: these are not its messages.
                if (useInboxStore.getState().selectedPhone !== phone) return;
                if (cursor) {
                    // Loading older messages — prepend (data is newest-first, reverse for display)
                    useInboxStore.getState().prependMessages(data.reverse());
                } else {
                    // Initial load — reverse for chronological display
                    setMessages(data.reverse());
                }
                setHasMoreMessages(data.length >= 50);
                setMessagesError(null);
            } catch (err) {
                console.error('Failed to load messages', err);
                setMessagesError(describeApiError(err, t('errors.messagesFallback')));
            } finally {
                setIsLoadingMessages(false);
            }
        },
        [instituteId, t]
    );

    // Initial load
    useEffect(() => {
        loadConversations(true);
    }, [instituteId, searchText, filter, leadFilters]);

    // Load messages when phone selected
    useEffect(() => {
        if (selectedPhone) {
            loadMessages(selectedPhone);
        }
    }, [selectedPhone, loadMessages]);

    // Polling — refresh conversation list only (lightweight).
    // Messages for the selected phone are NOT replaced to preserve scroll position.
    // User clicks "Refresh" or switches phones to get latest messages.
    useEffect(() => {
        pollRef.current = setInterval(() => {
            loadConversations(true);
        }, POLL_INTERVAL);

        return () => {
            if (pollRef.current) clearInterval(pollRef.current);
        };
    }, [loadConversations]);

    const handleRefresh = () => {
        loadConversations(true);
        if (selectedPhone) loadMessages(selectedPhone);
    };

    const handleLoadMore = () => {
        incrementOffset();
        loadConversations(false);
    };

    // The next chat nobody has marked: from the list on screen, else from the server, and then the
    // list shows only those, so that a refresh does not bring the marked ones back in between.
    const handleNext = async () => {
        const next = nextToMark(phones, selectedPhone, leads);
        if (next) {
            useInboxStore.getState().selectPhone(next);
            return;
        }
        setIsFindingNext(true);
        try {
            const unmarked = { ...leadFilters, tiers: [], notMarked: true };
            const found = (await getConversations(instituteId, 0, 30, filter, unmarked)).map(
                (c) => c.phone
            );
            const theirLeads = await queryClient.fetchQuery(inboxLeadsQuery(instituteId, found));
            const phone = nextToMark(found, selectedPhone, theirLeads);
            if (!phone) {
                toast.success(tLead('allMarked'));
                return;
            }
            const store = useInboxStore.getState();
            // They opened a chat or changed a filter meanwhile: leave them where they went.
            if (
                store.selectedPhone !== selectedPhone ||
                store.leadFilters !== leadFilters ||
                store.filter !== filter ||
                store.searchQuery !== searchQuery
            ) {
                return;
            }
            store.setSearchQuery('');
            store.setLeadFilters(unmarked);
            store.selectPhone(phone);
        } catch {
            toast.error(tLead('nextFailed'));
        } finally {
            setIsFindingNext(false);
        }
    };

    const showProfile = useCallback(() => setIsProfileOpen(true), []);
    const openProfile = useOpenLeadProfile(showProfile);
    const handleOpenProfile = (entry: InboxLeadEntry) =>
        void openProfile({
            userId: entry.user_id ?? null,
            audienceResponseId: entry.response_id,
            leadName: entry.lead_name ?? null,
            email: null,
            phone: selectedPhone,
        });

    const handleRetryMessages = () => {
        if (selectedPhone) loadMessages(selectedPhone);
    };

    const handleLoadOlderMessages = () => {
        const messages = useInboxStore.getState().messages;
        if (messages.length > 0) {
            const oldestTimestamp = messages[0]?.timestamp;
            if (selectedPhone && oldestTimestamp) {
                loadMessages(selectedPhone, oldestTimestamp);
            }
        }
    };

    // Conversations on the current page the chatbot handed over and nobody has closed. Counting
    // escalations rather than every unanswered chat keeps this an honest number: hand-overs are
    // few, so the page almost always holds all of them, while "unanswered" runs into the hundreds
    // and a page-scoped count of those would read like a total and be wrong.
    const waitingCount = useInboxStore((s) => s.conversations).filter((c) => c.escalationId).length;

    const waiting = waitingCount > 0 && (
        <StatusPill tone="warning">{t('waitingCount', { count: waitingCount })}</StatusPill>
    );
    const refreshButton = (
        <MyButton
            buttonType="secondary"
            scale="medium"
            layoutVariant="icon"
            onClick={handleRefresh}
            title={t('refresh')}
            aria-label={t('refresh')}
        >
            <ArrowClockwise size={16} />
        </MyButton>
    );

    return (
        <SidebarProvider
            style={LEAD_SHEET_STYLE}
            className="h-full overflow-hidden"
            defaultOpen={false}
            open={isProfileOpen}
            // Opened only for a lead: this also hears the app's Ctrl/Cmd+B, which must not.
            onOpenChange={(open) => !open && setIsProfileOpen(false)}
        >
            <div className="flex h-full w-full shrink-0 flex-col">
                {isInboxRoute ? (
                    <PageHeader
                        className={cn(
                            'shrink-0 border-b border-neutral-200 pb-3 pt-3 md:pt-4 lg:pt-5',
                            PAGE_MARGIN_X
                        )}
                        title={t('title')}
                        description={t('subtitle')}
                        meta={waiting}
                        actions={refreshButton}
                    />
                ) : (
                    // Inside the notification hub, which has the page's title.
                    <div className="flex shrink-0 items-center justify-end gap-2 border-b border-neutral-200 px-3 py-1.5">
                        {waiting}
                        {refreshButton}
                    </div>
                )}

                {/* Main content: conversation list + chat panel.
                On mobile only one pane is visible at a time (driven by selectedPhone). */}
                <div className="relative flex min-h-0 flex-1 overflow-hidden">
                    <ConversationList
                        onLoadMore={handleLoadMore}
                        onRetry={() => loadConversations(true)}
                        leads={leads}
                        leadFilters={
                            (leadsOffered || isLeadFiltered) && (
                                <LeadFilters instituteId={instituteId} />
                            )
                        }
                        isLeadFiltered={isLeadFiltered}
                    />
                    <ChatPanel
                        onLoadOlder={handleLoadOlderMessages}
                        onRetry={handleRetryMessages}
                        leadName={mainEntry(openLead)?.lead_name}
                        onToggleLead={
                            leadsOffered === false
                                ? undefined
                                : () => setIsLeadOpen((open) => !open)
                        }
                        isLeadOpen={isLeadOpen}
                    />
                    {selectedPhone && isLeadOpen && leadsOffered !== false && (
                        <LeadPanel
                            key={selectedPhone}
                            instituteId={instituteId}
                            phone={selectedPhone}
                            known={openLead}
                            onOpenProfile={handleOpenProfile}
                            onNext={() => void handleNext()}
                            findingNext={isFindingNext}
                            onClose={() => setIsLeadOpen(false)}
                        />
                    )}
                </div>
            </div>
            {/* Loaded on first use: it is the whole lead profile. */}
            {isProfileOpen && (
                <Suspense fallback={null}>
                    <StudentSidebar defaultLeadProfile />
                </Suspense>
            )}
        </SidebarProvider>
    );
}

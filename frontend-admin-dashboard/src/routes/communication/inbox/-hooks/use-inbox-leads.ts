import { useEffect, useMemo, useState } from 'react';
import { keepPreviousData, queryOptions, useQuery, type QueryClient } from '@tanstack/react-query';
import {
    getInboxLeads,
    leadsNotOffered,
    type InboxLead,
    type InboxLeads,
} from '../-services/inbox-leads-api';
import { withTier } from '../-utils/inbox-leads';

/** Also refreshed by invalidateLeadCaches, so a change made anywhere shows up here. */
const KEY = 'inbox-leads';

const retry = (failures: number, error: unknown) => !leadsNotOffered(error) && failures < 2;

/** The leads behind a page of chats. The order of the chats does not matter to the cache. */
export const inboxLeadsQuery = (instituteId: string, phones: string[]) => {
    const wanted = [...new Set(phones)].sort();
    return queryOptions({
        queryKey: [KEY, instituteId, 'page', wanted],
        queryFn: () => getInboxLeads(instituteId, wanted),
        staleTime: 60 * 1000,
        retry,
    });
};

export function useInboxLeads(instituteId: string, phones: string[]) {
    const query = useQuery({
        ...inboxLeadsQuery(instituteId, phones),
        enabled: !!instituteId && phones.length > 0,
        // More chats loaded, or the list moved: keep the tags of the rows already there.
        placeholderData: keepPreviousData,
    });
    // Remembered, because an empty list asks nothing: null until the first answer.
    const [offered, setOffered] = useState<boolean | null>(null);
    const { error, isSuccess } = query;
    useEffect(() => {
        if (isSuccess) setOffered(true);
        else if (error && leadsNotOffered(error)) setOffered(false);
    }, [isSuccess, error]);

    const leads = useMemo<InboxLeads>(() => query.data ?? {}, [query.data]);
    return { leads, offered };
}

/** The lead behind the open chat, with its next follow-up and last note. */
export function useInboxLead(instituteId: string, phone: string, known: InboxLead | undefined) {
    return useQuery({
        queryKey: [KEY, instituteId, 'chat', phone],
        queryFn: () => getInboxLeads(instituteId, [phone], true),
        enabled: !!instituteId && !!phone,
        staleTime: 15 * 1000,
        retry,
        placeholderData: known ? { [phone]: known } : undefined,
    });
}

/** Shows a new tier everywhere on the page at once, before the server has answered. */
export function showTier(queryClient: QueryClient, userId: string, tier: string) {
    queryClient.setQueriesData<InboxLeads>({ queryKey: [KEY] }, (leads) =>
        leads ? withTier(leads, userId, tier) : leads
    );
}

export const refreshInboxLeads = (queryClient: QueryClient) =>
    queryClient.invalidateQueries({ queryKey: [KEY] });

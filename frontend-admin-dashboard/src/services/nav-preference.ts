/**
 * A staff member's own left-menu choices ("Hide for me"), saved to their account
 * per institute (admin_core user_nav_preference). It only hides things on top of
 * what their role shows; reset returns them to the role's institute default.
 */
import { useCallback, useMemo } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { USER_NAV_PREFERENCE } from '@/constants/urls';

export interface NavPreference {
    hidden_group_ids: string[];
    hidden_tab_ids: string[];
}

const EMPTY: NavPreference = { hidden_group_ids: [], hidden_tab_ids: [] };

const key = (instituteId: string) => ['nav-preference', instituteId] as const;

async function fetchNavPreference(instituteId: string): Promise<NavPreference> {
    const { data } = await authenticatedAxiosInstance.get<Partial<NavPreference>>(
        USER_NAV_PREFERENCE(instituteId)
    );
    return {
        hidden_group_ids: Array.isArray(data?.hidden_group_ids) ? data.hidden_group_ids : [],
        hidden_tab_ids: Array.isArray(data?.hidden_tab_ids) ? data.hidden_tab_ids : [],
    };
}

export interface UseNavPreference {
    hiddenGroups: Set<string>;
    hiddenTabs: Set<string>;
    hasHidden: boolean;
    hideGroup: (id: string) => void;
    hideTab: (id: string) => void;
    reset: () => void;
}

/** The signed-in person's hidden groups and tabs, with optimistic hide/reset. */
export function useNavPreference(): UseNavPreference {
    const instituteId = getCurrentInstituteId() ?? '';
    const queryClient = useQueryClient();
    const { data } = useQuery({
        queryKey: key(instituteId),
        queryFn: () => fetchNavPreference(instituteId).catch(() => EMPTY),
        enabled: !!instituteId,
        staleTime: 5 * 60_000,
        retry: false,
    });
    const pref = data ?? EMPTY;

    const save = useMutation({
        mutationFn: (next: NavPreference) =>
            authenticatedAxiosInstance.put(USER_NAV_PREFERENCE(instituteId), next),
        onMutate: async (next) => {
            const previous = queryClient.getQueryData<NavPreference>(key(instituteId));
            queryClient.setQueryData(key(instituteId), next);
            return { previous };
        },
        onError: (_e, _next, ctx) => {
            if (ctx?.previous) queryClient.setQueryData(key(instituteId), ctx.previous);
        },
    });
    const clear = useMutation({
        mutationFn: () => authenticatedAxiosInstance.delete(USER_NAV_PREFERENCE(instituteId)),
        onMutate: async () => {
            const previous = queryClient.getQueryData<NavPreference>(key(instituteId));
            queryClient.setQueryData(key(instituteId), EMPTY);
            return { previous };
        },
        onError: (_e, _v, ctx) => {
            if (ctx?.previous) queryClient.setQueryData(key(instituteId), ctx.previous);
        },
    });

    const hiddenGroups = useMemo(() => new Set(pref.hidden_group_ids), [pref.hidden_group_ids]);
    const hiddenTabs = useMemo(() => new Set(pref.hidden_tab_ids), [pref.hidden_tab_ids]);

    const hideGroup = useCallback(
        (id: string) => {
            if (hiddenGroups.has(id)) return;
            save.mutate({ ...pref, hidden_group_ids: [...pref.hidden_group_ids, id] });
        },
        [hiddenGroups, pref, save]
    );
    const hideTab = useCallback(
        (id: string) => {
            if (hiddenTabs.has(id)) return;
            save.mutate({ ...pref, hidden_tab_ids: [...pref.hidden_tab_ids, id] });
        },
        [hiddenTabs, pref, save]
    );
    const reset = useCallback(() => clear.mutate(), [clear]);

    return {
        hiddenGroups,
        hiddenTabs,
        hasHidden: hiddenGroups.size + hiddenTabs.size > 0,
        hideGroup,
        hideTab,
        reset,
    };
}

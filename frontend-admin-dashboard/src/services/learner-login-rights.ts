import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getActiveRoleDisplaySettingsKey, getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { isUserAdmin } from '@/utils/userDetails';
import { LEARNER_LOGIN_RIGHTS } from '@/constants/urls';
import {
    getDisplaySettingsFromCache,
    getDisplaySettingsWithFallback,
} from '@/services/display-settings';
import type { LearnerManagementSettings } from '@/types/display-settings';

/** The server's answer: what the signed-in person may do with learners' logins. */
export interface LearnerLoginRights {
    /** Whether the server refuses what is not allowed. While false, only the display settings count. */
    enforced: boolean;
    view: boolean;
    edit: boolean;
    portal: boolean;
}

export interface LearnerLoginAccess {
    /** See a learner's username and password. */
    canView: boolean;
    /** Change them. */
    canEdit: boolean;
    /** Open the learner's portal. */
    canOpenPortal: boolean;
    /** Have the login sent to the learner, which the server leaves open to staff. */
    canShare: boolean;
}

/**
 * What the screens offer. Where the server enforces the rights they decide, and an admin can still
 * hide a control from the admin role in its own display settings. Everywhere else the role's display
 * settings decide alone.
 */
export const learnerLoginAccess = (
    settings: LearnerManagementSettings | null | undefined,
    viewerIsAdmin: boolean,
    rights: LearnerLoginRights | null | undefined
): LearnerLoginAccess => {
    const shown: LearnerLoginAccess = {
        canView: settings?.allowViewPassword ?? false,
        // Settings saved before this switch existed have no value: on for an admin, off otherwise.
        canEdit: settings?.allowEditCredentials ?? viewerIsAdmin,
        canOpenPortal: settings?.allowPortalAccess ?? false,
        canShare: settings?.allowViewPassword ?? false,
    };
    if (!rights?.enforced) return shown;
    return {
        canView: rights.view && (!viewerIsAdmin || shown.canView),
        canEdit: rights.edit && (!viewerIsAdmin || shown.canEdit),
        canOpenPortal: rights.portal && (!viewerIsAdmin || shown.canOpenPortal),
        canShare: !viewerIsAdmin || shown.canShare,
    };
};

export const useLearnerLoginRights = () => {
    const instituteId = getCurrentInstituteId() ?? '';
    return useQuery<LearnerLoginRights>({
        queryKey: ['LEARNER_LOGIN_RIGHTS', instituteId],
        queryFn: async () =>
            (
                await authenticatedAxiosInstance.get(LEARNER_LOGIN_RIGHTS, {
                    params: { instituteId },
                })
            ).data,
        enabled: !!instituteId,
        staleTime: 60 * 1000,
        retry: 1,
    });
};

/**
 * For screens that show a login without asking the display settings: whether the server withholds it
 * from the signed-in person.
 */
export const loginsWithheld = (rights: LearnerLoginRights | null | undefined): boolean =>
    !!rights?.enforced && !rights.view;

/**
 * Whether the server keeps a learner's email and mobile number from being changed by the signed-in
 * person: a learner signs in with them, so they go with the right to change the login.
 */
export const contactLocked = (rights: LearnerLoginRights | null | undefined): boolean =>
    !!rights?.enforced && !rights.edit;

/**
 * Whether to offer linking a guardian and a learner: a guardian sees what the learner sees, so it goes
 * with the right to change the login. Not offered until the server has answered.
 */
export const useMayLinkGuardian = (): boolean => {
    const rights = useLearnerLoginRights();
    return !rights.isLoading && !contactLocked(rights.data);
};

/** {@link loginsWithheld} for the signed-in person; `true` until the server has answered. */
export const useLoginsWithheld = (): boolean => {
    const rights = useLearnerLoginRights();
    return rights.isLoading || loginsWithheld(rights.data);
};

const NOTHING: LearnerLoginAccess = {
    canView: false,
    canEdit: false,
    canOpenPortal: false,
    canShare: false,
};

/**
 * The rights of the signed-in person, with the role's learner settings they were read from.
 * Nothing is offered while `isLoading`. When the server's answer cannot be had the display settings
 * decide what is shown; the server still refuses what is not allowed.
 */
export const useLearnerLoginAccess = () => {
    const [settings, setSettings] = useState<LearnerManagementSettings | null>(null);
    const [settingsRead, setSettingsRead] = useState(false);
    const viewerIsAdmin = useMemo(() => isUserAdmin(), []);
    const rights = useLearnerLoginRights();

    useEffect(() => {
        let cancelled = false;
        (async () => {
            const roleKey = getActiveRoleDisplaySettingsKey();
            try {
                const read =
                    getDisplaySettingsFromCache(roleKey)?.learnerManagement ??
                    (await getDisplaySettingsWithFallback(roleKey)).learnerManagement;
                if (!cancelled) setSettings(read ?? null);
            } finally {
                if (!cancelled) setSettingsRead(true);
            }
        })();
        return () => {
            cancelled = true;
        };
    }, []);

    // isLoading, not isPending: without an institute the question is never asked.
    const isLoading = !settingsRead || rights.isLoading;
    return {
        ...(isLoading ? NOTHING : learnerLoginAccess(settings, viewerIsAdmin, rights.data)),
        isLoading,
        settings,
    };
};

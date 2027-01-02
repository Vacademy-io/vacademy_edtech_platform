import { useEffect, useMemo, useState } from 'react';
import {
    getActiveRoleDisplaySettingsKey,
    getRolesForCurrentInstitute,
} from '@/lib/auth/instituteUtils';
import {
    getDisplaySettingsFromCache,
    getDisplaySettingsWithFallback,
} from '@/services/display-settings';

/**
 * Whether the signed-in user sees "Edit Lead" on a lead's profile.
 *
 * Admins always do. Everyone else does unless an admin switched "Allow editing lead profile"
 * OFF for their role in Display Settings. A settings blob saved before the switch existed has no
 * key and counts as ON, so nothing changes for any institute until an admin turns it off.
 *
 * Hides the button only. The server enforces the same rule (LearnerProfileEditGuard.requireCanEditLead).
 */
export const useCanEditLeadProfile = (): boolean => {
    const isAdmin = useMemo(
        () => getRolesForCurrentInstitute().some((r) => r.toUpperCase() === 'ADMIN'),
        []
    );
    // Start from the cached card if there is one, so a restricted user never sees a flash of the
    // button; otherwise start ON (the default) and settle when the card loads.
    const [allowed, setAllowed] = useState<boolean>(
        () =>
            getDisplaySettingsFromCache(getActiveRoleDisplaySettingsKey())?.learnerManagement
                ?.allowEditLeadProfile !== false
    );

    useEffect(() => {
        if (isAdmin) return;
        let cancelled = false;
        const load = async () => {
            const roleKey = getActiveRoleDisplaySettingsKey();
            const settings =
                getDisplaySettingsFromCache(roleKey)?.learnerManagement ||
                (await getDisplaySettingsWithFallback(roleKey)).learnerManagement;
            if (!cancelled) setAllowed(settings?.allowEditLeadProfile !== false);
        };
        // A failed load leaves the user as they were: able to edit.
        load().catch(() => undefined);
        return () => {
            cancelled = true;
        };
    }, [isAdmin]);

    return isAdmin ? true : allowed;
};

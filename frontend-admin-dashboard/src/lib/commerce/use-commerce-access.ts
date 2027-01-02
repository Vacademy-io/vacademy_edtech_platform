import { useEffect, useMemo, useState } from 'react';
import { getActiveRoleDisplaySettingsKey, getRolesForCurrentInstitute } from '@/lib/auth/instituteUtils';
import { CUSTOM_ROLE_DISPLAY_SETTINGS_KEY } from '@/types/display-settings';
import {
    DISPLAY_SETTINGS_UPDATED_EVENT,
    getDisplaySettingsFromCache,
} from '@/services/display-settings';
import {
    readCurrentInstituteIdSafely,
    useCapabilities,
    useCapabilitiesStore,
} from '@/services/capabilities';
import { type CommerceAccess, resolveCommerceAccess, roleCardGrantsShop } from './commerce-access';

/** Roles can come from storage or a cookie that is unreadable; that means "none". */
function readRolesSafely(): string[] {
    try {
        return getRolesForCurrentInstitute();
    } catch {
        return [];
    }
}

export interface CommerceAccessState extends CommerceAccess {
    /**
     * False while `/capabilities/v1/me` has not answered for this institute. The
     * access object already reads as "module off" then (fail closed); screens use
     * this to show a skeleton instead of the locked page for that moment. A call
     * that FAILED counts as resolved: the answer stays "off".
     */
    isResolved: boolean;
}

/**
 * The signed-in person's commerce access in the CURRENT institute. Institute
 * scoped on purpose, like useHrRole: a store manager here is nobody elsewhere.
 */
/**
 * Does the person's CUSTOM role have a Store tab switched on in Display Settings? Read from
 * the cached card (the same one the sidebar uses). Only custom roles count; the server reads
 * the same switch, so the sidebar never offers a screen the server would refuse.
 */
function readCustomRoleGrant(): boolean {
    try {
        const key = getActiveRoleDisplaySettingsKey();
        if (!key.startsWith(CUSTOM_ROLE_DISPLAY_SETTINGS_KEY)) return false;
        return roleCardGrantsShop(getDisplaySettingsFromCache(key));
    } catch {
        return false;
    }
}

export function useCommerceAccess(): CommerceAccessState {
    const { can, isLoaded } = useCapabilities();
    const failed = useCapabilitiesStore((s) => s.status === 'error');
    const instituteId = readCurrentInstituteIdSafely();
    // A save in Display Settings, or the first fetch of the role's card, re-caches it.
    const [settingsVersion, setSettingsVersion] = useState(0);
    useEffect(() => {
        const bump = () => setSettingsVersion((v) => v + 1);
        window.addEventListener(DISPLAY_SETTINGS_UPDATED_EVENT, bump);
        return () => window.removeEventListener(DISPLAY_SETTINGS_UPDATED_EVENT, bump);
    }, []);
    return useMemo(() => {
        const access = resolveCommerceAccess({
            roles: readRolesSafely(),
            isFeatureOn: can,
            customRoleGrant: readCustomRoleGrant(),
        });
        return { ...access, isResolved: isLoaded || failed };
        // instituteId: the roles are read per institute, so a switch must recompute.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [can, isLoaded, failed, instituteId, settingsVersion]);
}

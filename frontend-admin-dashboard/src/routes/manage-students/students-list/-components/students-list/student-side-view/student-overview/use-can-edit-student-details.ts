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
 * Whether the signed-in user may open "Edit Details" on a learner's (or lead's) profile.
 *
 * The switch applies to people who hold the TEACHER role and not ADMIN: they get the button
 * only when an admin turned "Allow Editing Learner Details" on for their role in Display
 * Settings. A settings blob saved before the flag existed has no key, so a teacher on an old
 * blob does not get it, and until the settings load a teacher sees no button rather than a
 * flash of one.
 *
 * Everyone else (admins, counsellors, other custom roles) is unchanged: they always had this
 * button and still do. Custom roles read the teacher defaults when merged, so applying the
 * flag to them would have switched the button off for every existing custom role.
 *
 * Hides the button only. The server enforces the same rule (LearnerProfileEditGuard).
 */
export const useCanEditStudentDetails = (): boolean => {
    const teacherRestricted = useMemo(() => {
        const roles = getRolesForCurrentInstitute().map((r) => r.toUpperCase());
        return roles.includes('TEACHER') && !roles.includes('ADMIN');
    }, []);
    const [allowed, setAllowed] = useState<boolean>(false);

    useEffect(() => {
        if (!teacherRestricted) return;
        let cancelled = false;
        const load = async () => {
            const roleKey = getActiveRoleDisplaySettingsKey();
            const settings =
                getDisplaySettingsFromCache(roleKey)?.learnerManagement ||
                (await getDisplaySettingsWithFallback(roleKey)).learnerManagement;
            if (!cancelled) setAllowed(settings?.allowEditStudentDetails === true);
        };
        load().catch(() => {
            if (!cancelled) setAllowed(false);
        });
        return () => {
            cancelled = true;
        };
    }, [teacherRestricted]);

    return teacherRestricted ? allowed : true;
};

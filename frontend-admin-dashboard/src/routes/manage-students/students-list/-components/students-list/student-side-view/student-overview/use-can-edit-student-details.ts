import { useEffect, useMemo, useState } from 'react';
import { isTeacherOnlyRoles } from '@/lib/auth/teacher-only';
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
 * The switch applies to people whose only staff role is TEACHER (not ADMIN, and no other staff
 * role such as COUNSELLOR): they get the button
 * only when an admin turned "Allow Editing Learner Details" on for their role in Display
 * Settings. A settings blob saved before the flag existed has no key, so a teacher on an old
 * blob does not get it, and until the settings load a teacher sees no button rather than a
 * flash of one.
 *
 * Everyone else (admins, counsellors, other custom roles, a teacher who also holds one of them)
 * is unchanged: they always had this button and still do. Custom roles read the teacher defaults when merged, so applying the
 * flag to them would have switched the button off for every existing custom role.
 *
 * Hides the button only. The server enforces the same rule (LearnerProfileEditGuard).
 */
export const useCanEditStudentDetails = (): boolean => {
    const teacherRestricted = useMemo(() => isTeacherOnlyRoles(getRolesForCurrentInstitute()), []);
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

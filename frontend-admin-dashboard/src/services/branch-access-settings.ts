/**
 * Branch access of an institute (institute setting BRANCH_ACCESS_SETTING): whether staff who are
 * not institute admins see every branch, or only the branches assigned to them.
 *
 * A save is read-merge-write: other keys in the stored value are sent back untouched.
 *
 * Backend: admin_core_service `features/suborg/service/SubOrgAccessScopeService`.
 */
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { GET_INSITITUTE_SETTINGS, SAVE_INSTITUTE_SETTING } from '@/constants/urls';

export const BRANCH_ACCESS_SETTING_KEY = 'BRANCH_ACCESS_SETTING';
export const BRANCH_ACCESS_QUERY_KEY = 'branch-access-settings';

type RawSetting = Record<string, unknown>;

const isPlainObject = (value: unknown): value is RawSetting =>
    typeof value === 'object' && value !== null && !Array.isArray(value);

/** Same reading as the server: true only for a real true (or the text "true"). */
export function readStaffSeeOnlyAssignedBranches(raw: unknown): boolean {
    if (!isPlainObject(raw)) return false;
    const value = raw.staffSeeOnlyAssignedBranches;
    return value === true || (typeof value === 'string' && value.trim().toLowerCase() === 'true');
}

const fetchRaw = async (instituteId: string): Promise<RawSetting | null> => {
    const res = await authenticatedAxiosInstance.get(GET_INSITITUTE_SETTINGS, {
        params: { instituteId, settingKey: BRANCH_ACCESS_SETTING_KEY },
    });
    const data = (res.data as { data?: unknown } | null | undefined)?.data;
    return isPlainObject(data) ? data : null;
};

export const fetchStaffSeeOnlyAssignedBranches = async (instituteId: string): Promise<boolean> =>
    readStaffSeeOnlyAssignedBranches(await fetchRaw(instituteId));

export const saveStaffSeeOnlyAssignedBranches = async (
    instituteId: string,
    on: boolean
): Promise<boolean> => {
    const latest = await fetchRaw(instituteId);
    const merged = { ...(latest ?? {}), staffSeeOnlyAssignedBranches: on };
    await authenticatedAxiosInstance.post(
        SAVE_INSTITUTE_SETTING,
        // snake_case: GenericSettingRequest is annotated SnakeCaseStrategy.
        { setting_name: 'Branch access', setting_data: merged },
        { params: { instituteId, settingKey: BRANCH_ACCESS_SETTING_KEY } }
    );
    return readStaffSeeOnlyAssignedBranches(merged);
};

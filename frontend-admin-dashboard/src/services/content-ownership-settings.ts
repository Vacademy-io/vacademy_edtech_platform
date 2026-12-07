/**
 * Branch lectures of an institute (institute setting CONTENT_OWNERSHIP_SETTING):
 * whether branch staff are limited to their own lectures, and which roles may
 * still change content shared by all batches.
 *
 * The stored value may carry keys this screen does not know, so a save is
 * read-merge-write: the saved value is read again, only the two keys below are
 * replaced and everything else is sent back untouched.
 *
 * Backend: admin_core_service `features/content_scope/service/ContentScopeGuard`.
 */
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { GET_INSITITUTE_SETTINGS, SAVE_INSTITUTE_SETTING } from '@/constants/urls';

export const CONTENT_OWNERSHIP_SETTING_KEY = 'CONTENT_OWNERSHIP_SETTING';
export const CONTENT_OWNERSHIP_QUERY_KEY = 'content-ownership-settings';

export interface ContentOwnershipValues {
    /** Branch staff may change only lectures that belong to their own batches. */
    branchLectures: boolean;
    /** Role names whose branch staff may also change shared lectures, subjects and modules. */
    sharedContentRoles: string[];
}

/** What applies when the institute has never saved the setting: nothing changes. */
export const CONTENT_OWNERSHIP_DEFAULTS: ContentOwnershipValues = {
    branchLectures: false,
    sharedContentRoles: [],
};

type RawSetting = Record<string, unknown>;

const isPlainObject = (value: unknown): value is RawSetting =>
    typeof value === 'object' && value !== null && !Array.isArray(value);

/** Trimmed, non-empty, de-duplicated ignoring case (the server matches ignoring case). */
export function cleanRoleNames(value: unknown): string[] {
    if (!Array.isArray(value)) return [];
    const seen = new Set<string>();
    const names: string[] = [];
    value.forEach((item) => {
        if (typeof item !== 'string') return;
        const name = item.trim();
        if (!name || seen.has(name.toUpperCase())) return;
        seen.add(name.toUpperCase());
        names.push(name);
    });
    return names;
}

/** The stored value as this screen shows it. Same reading as the server: only a real true is on. */
export function readContentOwnership(raw: unknown): ContentOwnershipValues {
    if (!isPlainObject(raw)) return { ...CONTENT_OWNERSHIP_DEFAULTS, sharedContentRoles: [] };
    return {
        branchLectures: raw.branchLectures === true,
        sharedContentRoles: cleanRoleNames(raw.sharedContentRoles),
    };
}

/** Everything already stored, with this screen's two keys replaced. */
export function mergeContentOwnership(raw: unknown, values: ContentOwnershipValues): RawSetting {
    return {
        ...(isPlainObject(raw) ? raw : {}),
        branchLectures: values.branchLectures,
        sharedContentRoles: cleanRoleNames(values.sharedContentRoles),
    };
}

/** True when `roleName` is in `selected`, ignoring case and spaces at the ends. */
export function isRoleSelected(selected: readonly string[], roleName: string): boolean {
    const wanted = roleName.trim().toUpperCase();
    return selected.some((name) => name.trim().toUpperCase() === wanted);
}

/** The stored value exactly as saved; null when never saved. Throws when the read fails. */
export const fetchContentOwnershipRaw = async (instituteId: string): Promise<RawSetting | null> => {
    const res = await authenticatedAxiosInstance.get(GET_INSITITUTE_SETTINGS, {
        params: { instituteId, settingKey: CONTENT_OWNERSHIP_SETTING_KEY },
    });
    const data = (res.data as { data?: unknown } | null | undefined)?.data;
    return isPlainObject(data) ? data : null;
};

export const fetchContentOwnership = async (
    instituteId: string
): Promise<ContentOwnershipValues> => readContentOwnership(await fetchContentOwnershipRaw(instituteId));

/** Read the latest stored value, merge this screen's keys into it, and save the result. */
export const saveContentOwnership = async (
    instituteId: string,
    values: ContentOwnershipValues
): Promise<ContentOwnershipValues> => {
    const latest = await fetchContentOwnershipRaw(instituteId);
    const merged = mergeContentOwnership(latest, values);
    await authenticatedAxiosInstance.post(
        SAVE_INSTITUTE_SETTING,
        // snake_case: GenericSettingRequest is annotated SnakeCaseStrategy.
        { setting_name: 'Content ownership', setting_data: merged },
        { params: { instituteId, settingKey: CONTENT_OWNERSHIP_SETTING_KEY } }
    );
    return readContentOwnership(merged);
};

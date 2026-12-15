/**
 * useNameSplitSetting — the institute's "Separate first and last name" option
 * (NAME_SPLIT_SETTING). Off unless the backend says otherwise, so every caller keeps
 * today's single Full Name behaviour while it loads or when the request fails.
 */
import { useQuery, useQueryClient } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { NAME_SPLIT_SETTING_URL } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { normalizeNameKey, withKnownLast, type NameSplitSetting } from '@/lib/name-split';

export const NAME_SPLIT_QUERY_KEY = ['name-split-setting'] as const;

const OFF: NameSplitSetting = { enabled: false };

/** The setting last read from the server, for code that is not a React component. */
let lastKnown: NameSplitSetting = OFF;
export const getKnownNameSplitSetting = (): NameSplitSetting => lastKnown;

export const fetchNameSplitSetting = async (): Promise<NameSplitSetting> => {
    const instituteId = getCurrentInstituteId();
    if (!instituteId) return OFF;
    try {
        const res = await authenticatedAxiosInstance.get<NameSplitSetting>(NAME_SPLIT_SETTING_URL, {
            params: { instituteId },
        });
        const value = res.data && typeof res.data === 'object' ? { ...OFF, ...res.data } : OFF;
        lastKnown = value;
        return value;
    } catch {
        return OFF;
    }
};

/**
 * Form builders lock the name fields: the default name field (key full_name..., labelled
 * First Name when names are separate) always, and Last Name while names are separate.
 */
export const isLockedNameField = (fieldKey?: string | null, fieldId?: string | null): boolean => {
    const key = normalizeNameKey(fieldKey);
    if (key === 'fullname') return true;
    const s = lastKnown;
    if (!s.enabled) return false;
    if (fieldId && s.last_name_field_id && fieldId === s.last_name_field_id) return true;
    return key === 'lastname';
};

export const saveNameSplitSetting = async (enabled: boolean): Promise<NameSplitSetting> => {
    const instituteId = getCurrentInstituteId();
    const res = await authenticatedAxiosInstance.post<NameSplitSetting>(NAME_SPLIT_SETTING_URL, null, {
        params: { instituteId, enabled },
    });
    return res.data;
};

export const useNameSplitSetting = () => {
    const query = useQuery({
        queryKey: [...NAME_SPLIT_QUERY_KEY, getCurrentInstituteId()],
        queryFn: fetchNameSplitSetting,
        staleTime: 5 * 60 * 1000,
    });
    const setting = query.data ?? OFF;
    return { setting, enabled: setting.enabled === true, isLoading: query.isLoading };
};

export const useInvalidateNameSplitSetting = () => {
    const queryClient = useQueryClient();
    return () => queryClient.invalidateQueries({ queryKey: NAME_SPLIT_QUERY_KEY });
};

/**
 * While names are separate, First Name and Last Name are always required on invite and
 * audience forms (the server enforces it on save too).
 */
export const isAlwaysRequiredNameField = (fieldKey?: string | null, fieldId?: string | null): boolean => {
    const s = lastKnown;
    if (!s.enabled) return false;
    if (fieldId && (fieldId === s.first_name_field_id || fieldId === s.last_name_field_id)) return true;
    const key = normalizeNameKey(fieldKey);
    return key === 'fullname' || key === 'firstname' || key === 'lastname';
};

const PLACEHOLDER_LAST = new Set(['n/a', 'na', '-', '.', 'none', 'null']);

/**
 * First and last name for message placeholders ({{first_name}} / {{last_name}}). With
 * separate names on, uses the learner's stored Last Name answer (custom fields keyed by
 * field id, as on student-list rows), so "Mary Anne" stays whole. Otherwise, or when the
 * answer is missing or a placeholder such as N/A, splits the full name at its first space.
 */
export const nameHalvesOf = (
    fullName?: string | null,
    customFields?: Record<string, unknown> | null
): { first: string; last: string } => {
    const s = lastKnown;
    const raw =
        s.enabled && s.last_name_field_id && customFields
            ? customFields[s.last_name_field_id]
            : undefined;
    const stored = typeof raw === 'string' ? raw.trim() : '';
    const last = stored && !PLACEHOLDER_LAST.has(stored.toLowerCase()) ? stored : '';
    return withKnownLast(fullName, last);
};

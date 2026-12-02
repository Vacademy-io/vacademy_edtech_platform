/**
 * "Teachers see only their assigned batches" (institute setting TEACHER_SCOPE_SETTING.enabled).
 *
 * When on, a TEACHER who is not an ADMIN sees only the courses, batches and learners of their
 * faculty assignments. The server enforces it (course lists, batch lists, learner lists); this
 * file only reads the switch for Settings and asks the server what the signed-in user may see,
 * so screens can explain an empty result ("no batches assigned yet").
 *
 * Backend: admin_core_service `features/teacher_scope`.
 */
import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { GET_INSITITUTE_SETTINGS, TEACHER_SCOPE_ME } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';

export const TEACHER_SCOPE_SETTING_KEY = 'TEACHER_SCOPE_SETTING';
export const TEACHER_SCOPE_SETTINGS_QUERY_KEY = 'teacher-scope-settings';
export const TEACHER_SCOPE_ME_QUERY_KEY = 'teacher-scope-me';

const SAVE_SETTING_URL = GET_INSITITUTE_SETTINGS.replace('/get', '/save-setting');

export interface TeacherScopeSettings {
    enabled: boolean;
}

export const TEACHER_SCOPE_SETTINGS_DEFAULTS: TeacherScopeSettings = { enabled: false };

export interface TeacherScopeMe {
    enabled: boolean;
    /** True when this user sees only `batch_ids` / `course_ids`. */
    restricted: boolean;
    batch_ids: string[];
    course_ids: string[];
}

export const TEACHER_SCOPE_OFF: TeacherScopeMe = {
    enabled: false,
    restricted: false,
    batch_ids: [],
    course_ids: [],
};

/** The stored setting_data as saved (other fields included), or null when never saved. */
const fetchRawSetting = async (instituteId: string): Promise<Record<string, unknown> | null> => {
    const res = await authenticatedAxiosInstance.get(GET_INSITITUTE_SETTINGS, {
        params: { instituteId, settingKey: TEACHER_SCOPE_SETTING_KEY },
    });
    const data = res.data?.data;
    return data && typeof data === 'object' && !Array.isArray(data)
        ? (data as Record<string, unknown>)
        : null;
};

/** Throws on failure: the Settings page must show an error, not a false "off". */
export const fetchTeacherScopeSettings = async (): Promise<TeacherScopeSettings> => {
    const instituteId = getCurrentInstituteId();
    if (!instituteId) return TEACHER_SCOPE_SETTINGS_DEFAULTS;
    const data = await fetchRawSetting(instituteId);
    return { enabled: data?.enabled === true };
};

/** Read-before-save: only `enabled` changes; anything else stored is kept. */
export const saveTeacherScopeSettings = async (data: TeacherScopeSettings): Promise<void> => {
    const instituteId = getCurrentInstituteId();
    if (!instituteId) throw new Error('No institute selected');
    const current = await fetchRawSetting(instituteId);
    await authenticatedAxiosInstance.post(
        SAVE_SETTING_URL,
        // snake_case: GenericSettingRequest is annotated SnakeCaseStrategy.
        {
            setting_name: 'Teacher scope',
            setting_data: { ...(current ?? {}), enabled: data.enabled },
        },
        { params: { instituteId, settingKey: TEACHER_SCOPE_SETTING_KEY } }
    );
};

const normalizeMe = (raw: unknown): TeacherScopeMe => {
    if (!raw || typeof raw !== 'object') return TEACHER_SCOPE_OFF;
    const r = raw as Record<string, unknown>;
    const ids = (v: unknown) =>
        Array.isArray(v) ? v.filter((x): x is string => typeof x === 'string') : [];
    return {
        enabled: r.enabled === true,
        restricted: r.restricted === true,
        batch_ids: ids(r.batch_ids),
        course_ids: ids(r.course_ids),
    };
};

/**
 * What the signed-in user may see. Any failure reads as "not restricted": the server still
 * enforces the scope, this only decides which empty-state message to show.
 */
export function useTeacherScope(): TeacherScopeMe {
    const instituteId = getCurrentInstituteId() || '';
    const { data } = useQuery({
        queryKey: [TEACHER_SCOPE_ME_QUERY_KEY, instituteId],
        queryFn: async () => {
            const res = await authenticatedAxiosInstance.get(TEACHER_SCOPE_ME, {
                params: { instituteId },
            });
            return normalizeMe(res.data);
        },
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
        retry: false,
        refetchOnWindowFocus: false,
    });
    return data ?? TEACHER_SCOPE_OFF;
}

/** True when this user is limited and has no batch assigned: every list is empty on purpose. */
export const hasNoAssignedBatches = (scope: TeacherScopeMe): boolean =>
    scope.restricted && scope.batch_ids.length === 0;

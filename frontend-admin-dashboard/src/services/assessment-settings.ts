import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getInstituteId } from '@/constants/helper';
import { BASE_URL } from '@/constants/urls';
import {
    AssessmentSettingsData,
    AssessmentSettingsRequest,
    AssessmentSettingsResponse,
    DEFAULT_ASSESSMENT_SETTINGS,
    DEFAULT_REPORT_BRANDING,
    mergeEvalezySettings,
    mergeExamExperience,
    normalizeAiReportSettings,
    normalizeCommentPlacement,
    normalizePerformanceRemarks,
    normalizeRemarksLanguage,
    normalizeStudentMapping,
} from '@/types/assessment-settings';

const SETTINGS_KEY = 'ASSESSMENT_SETTING';
const LOCALSTORAGE_PREFIX = 'assessment-settings-cache';
const CACHE_EXPIRY_HOURS = 24;

const getLocalStorageKey = (instituteId: string | null | undefined): string | null => {
    if (!instituteId) return null;
    return `${LOCALSTORAGE_PREFIX}-${instituteId}`;
};

interface CachedSettings {
    data: AssessmentSettingsData;
    timestamp: number;
    instituteId: string;
}

export const mergeWithDefaults = (
    settings: Partial<AssessmentSettingsData>
): AssessmentSettingsData => {
    return {
        offlineEntry: {
            ...DEFAULT_ASSESSMENT_SETTINGS.offlineEntry,
            ...settings?.offlineEntry,
        },
        reportBranding: {
            ...DEFAULT_REPORT_BRANDING,
            ...settings?.reportBranding,
        },
        resultNotifications: {
            version: settings?.resultNotifications?.version ?? 1,
            roles: settings?.resultNotifications?.roles ?? {},
            // Kept only when turned off; absent reads as on.
            ...(settings?.resultNotifications?.parents === false && { parents: false }),
        },
        learnerRequestNotifications: {
            version: settings?.learnerRequestNotifications?.version ?? 1,
            roles: settings?.learnerRequestNotifications?.roles ?? {},
            channels: {
                inApp: settings?.learnerRequestNotifications?.channels?.inApp !== false,
                email: settings?.learnerRequestNotifications?.channels?.email !== false,
            },
        },
        examExperience: mergeExamExperience(settings?.examExperience),
        aiCopyCheck: {
            commentPlacement: normalizeCommentPlacement(settings?.aiCopyCheck?.commentPlacement),
            // Instructions and the spelling check belong to each test (copy_check_config), not here.
            ...(settings?.aiCopyCheck?.penStyle && {
                penStyle: settings.aiCopyCheck.penStyle,
            }),
            // Kept only when it is a real choice; absent reads as ASK.
            ...(normalizeStudentMapping(settings?.aiCopyCheck?.studentMapping) !== 'ASK' && {
                studentMapping: normalizeStudentMapping(settings?.aiCopyCheck?.studentMapping),
            }),
            // Kept only when it is a real choice; absent reads as AUTO.
            ...(normalizeRemarksLanguage(settings?.aiCopyCheck?.remarksLanguage) !== 'AUTO' && {
                remarksLanguage: normalizeRemarksLanguage(settings?.aiCopyCheck?.remarksLanguage),
            }),
        },
        assessmentFolders: {
            enabled: settings?.assessmentFolders?.enabled === true,
        },
        questionPaperFolders: {
            enabled: settings?.questionPaperFolders?.enabled === true,
        },
        evalezy: mergeEvalezySettings(settings?.evalezy),
        // Rebuilt like every other key: a key left out here would be dropped on the next save.
        performanceRemarks: normalizePerformanceRemarks(settings?.performanceRemarks),
        aiReport: normalizeAiReportSettings(settings?.aiReport),
    };
};

const getCachedSettings = (): AssessmentSettingsData | null => {
    try {
        const instituteId = getInstituteId();
        if (!instituteId) return null;

        const key = getLocalStorageKey(instituteId);
        if (!key) return null;

        const cached = localStorage.getItem(key);
        if (!cached) return null;

        const cachedData: CachedSettings = JSON.parse(cached);
        const cacheAge = Date.now() - cachedData.timestamp;
        if (cacheAge > CACHE_EXPIRY_HOURS * 60 * 60 * 1000) {
            localStorage.removeItem(key);
            return null;
        }

        return mergeWithDefaults(cachedData.data);
    } catch {
        return null;
    }
};

const setCachedSettings = (settings: AssessmentSettingsData): void => {
    try {
        const instituteId = getInstituteId();
        if (!instituteId) return;

        const key = getLocalStorageKey(instituteId);
        if (!key) return;

        localStorage.setItem(
            key,
            JSON.stringify({ data: settings, timestamp: Date.now(), instituteId } as CachedSettings)
        );
    } catch {
        // ignore
    }
};

const fetchFromAPI = async (): Promise<AssessmentSettingsData> => {
    try {
        const instituteId = getInstituteId();
        if (!instituteId) return DEFAULT_ASSESSMENT_SETTINGS;

        const response = await authenticatedAxiosInstance.get<AssessmentSettingsResponse>(
            `${BASE_URL}/admin-core-service/institute/setting/v1/get`,
            { params: { instituteId, settingKey: SETTINGS_KEY } }
        );

        if (response.data?.data && Object.keys(response.data.data).length > 0) {
            const settings = mergeWithDefaults(response.data.data);
            setCachedSettings(settings);
            return settings;
        }

        return DEFAULT_ASSESSMENT_SETTINGS;
    } catch {
        return DEFAULT_ASSESSMENT_SETTINGS;
    }
};

export const getAssessmentSettings = async (
    forceRefresh = false
): Promise<AssessmentSettingsData> => {
    if (forceRefresh) return fetchFromAPI();

    const cached = getCachedSettings();
    if (cached) return cached;

    return fetchFromAPI();
};

export const getAssessmentSettingsFromCache = (): AssessmentSettingsData => {
    return getCachedSettings() || DEFAULT_ASSESSMENT_SETTINGS;
};

/**
 * For a form that saves the whole document. Unlike getAssessmentSettings, a failed read throws
 * instead of returning the defaults, which a later save would write over the institute's settings.
 */
export const loadAssessmentSettingsStrict = async (): Promise<AssessmentSettingsData> => {
    const instituteId = getInstituteId();
    if (!instituteId) throw new Error('Institute ID not found');
    const response = await authenticatedAxiosInstance.get<AssessmentSettingsResponse>(
        `${BASE_URL}/admin-core-service/institute/setting/v1/get`,
        { params: { instituteId, settingKey: SETTINGS_KEY } }
    );
    const saved = response.data?.data;
    return saved && Object.keys(saved).length > 0 ? mergeWithDefaults(saved) : DEFAULT_ASSESSMENT_SETTINGS;
};

export const saveAssessmentSettings = async (settings: AssessmentSettingsData): Promise<void> => {
    const instituteId = getInstituteId();
    if (!instituteId) throw new Error('Institute ID not found');

    const requestData: AssessmentSettingsRequest = {
        setting_name: 'Assessment Configuration',
        setting_data: settings,
    };

    await authenticatedAxiosInstance.post(
        `${BASE_URL}/admin-core-service/institute/setting/v1/save-setting`,
        requestData,
        { params: { instituteId, settingKey: SETTINGS_KEY } }
    );

    setCachedSettings(mergeWithDefaults(settings));
};

export const clearAssessmentSettingsCache = (): void => {
    try {
        const instituteId = getInstituteId();
        const key = getLocalStorageKey(instituteId);
        if (key) localStorage.removeItem(key);
    } catch {
        // ignore
    }
};

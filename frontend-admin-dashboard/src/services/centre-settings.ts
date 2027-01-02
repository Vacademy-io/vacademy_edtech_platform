/**
 * Centre rules of an institute (institute setting CENTRE_SETTING): what the staff of a centre
 * may see and do with fees.
 *
 * The stored value is shared with other screens and services, so a save here is
 * read-merge-write: the saved value is read again, only the four keys below are replaced and
 * every other key is sent back untouched (see {@link mergeCentreSettings}).
 *
 * Backend: admin_core_service `features/centre/service/CentreSettings` and `CentreScopeGuard`.
 */
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { GET_INSITITUTE_SETTINGS, SAVE_INSTITUTE_SETTING } from '@/constants/urls';

export const CENTRE_SETTING_KEY = 'CENTRE_SETTING';
export const CENTRE_SETTINGS_QUERY_KEY = 'centre-settings';

export interface CentreSettingsValues {
    /** Centre staff see only their own centre's fees. */
    scopeFinanceToCentre: boolean;
    /** Centre staff may record an offline payment and give a discount for their own students. */
    centreCollection: boolean;
    /** Largest discount (percent of the fee, 0-100) centre staff may give. */
    centreMaxDiscountPercent: number;
    /** Centre staff may enrol a student on one of the institute's fee plans. */
    centreFeePlanEnrolment: boolean;
}

/** What applies when the institute has never saved the setting: nothing changes. */
export const CENTRE_SETTINGS_DEFAULTS: CentreSettingsValues = {
    scopeFinanceToCentre: false,
    centreCollection: false,
    centreMaxDiscountPercent: 0,
    centreFeePlanEnrolment: false,
};

type RawSetting = Record<string, unknown>;

const isPlainObject = (value: unknown): value is RawSetting =>
    typeof value === 'object' && value !== null && !Array.isArray(value);

/** Same reading as the server: true only for a real true (or the text "true"). */
const asBoolean = (value: unknown): boolean =>
    value === true || (typeof value === 'string' && value.trim().toLowerCase() === 'true');

/** 0-100; anything unreadable or negative is 0, anything above 100 is 100. */
export function clampDiscountPercent(value: unknown): number {
    const n =
        typeof value === 'number' ? value : typeof value === 'string' ? Number(value.trim()) : NaN;
    if (!Number.isFinite(n) || n <= 0) return 0;
    return n > 100 ? 100 : n;
}

/**
 * The stored value as this screen shows it. Mirrors the server's defaults: the fee-plan switch
 * follows the collection switch until it has been saved on its own.
 */
export function readCentreSettings(raw: unknown): CentreSettingsValues {
    if (!isPlainObject(raw)) return { ...CENTRE_SETTINGS_DEFAULTS };
    const centreCollection = asBoolean(raw.centreCollection);
    const enrolment = raw.centreFeePlanEnrolment;
    return {
        scopeFinanceToCentre: asBoolean(raw.scopeFinanceToCentre),
        centreCollection,
        centreMaxDiscountPercent: clampDiscountPercent(raw.centreMaxDiscountPercent),
        centreFeePlanEnrolment:
            enrolment === undefined || enrolment === null ? centreCollection : asBoolean(enrolment),
    };
}

/**
 * The value to save: everything already stored, with this screen's four keys replaced. Keys
 * this screen does not know are kept exactly as they were.
 */
export function mergeCentreSettings(raw: unknown, values: CentreSettingsValues): RawSetting {
    return {
        ...(isPlainObject(raw) ? raw : {}),
        scopeFinanceToCentre: values.scopeFinanceToCentre,
        centreCollection: values.centreCollection,
        centreMaxDiscountPercent: clampDiscountPercent(values.centreMaxDiscountPercent),
        centreFeePlanEnrolment: values.centreFeePlanEnrolment,
    };
}

/**
 * The stored value exactly as saved; null when the institute has never saved it. Throws when
 * the read fails: a save must never be built on a value that could not be read.
 */
export const fetchCentreSettingRaw = async (instituteId: string): Promise<RawSetting | null> => {
    const res = await authenticatedAxiosInstance.get(GET_INSITITUTE_SETTINGS, {
        params: { instituteId, settingKey: CENTRE_SETTING_KEY },
    });
    const data = (res.data as { data?: unknown } | null | undefined)?.data;
    return isPlainObject(data) ? data : null;
};

export const fetchCentreSettings = async (instituteId: string): Promise<CentreSettingsValues> =>
    readCentreSettings(await fetchCentreSettingRaw(instituteId));

/** Read the latest stored value, merge this screen's keys into it, and save the result. */
export const saveCentreSettings = async (
    instituteId: string,
    values: CentreSettingsValues
): Promise<CentreSettingsValues> => {
    const latest = await fetchCentreSettingRaw(instituteId);
    const merged = mergeCentreSettings(latest, values);
    await authenticatedAxiosInstance.post(
        SAVE_INSTITUTE_SETTING,
        // snake_case: GenericSettingRequest is annotated SnakeCaseStrategy.
        { setting_name: 'Centre settings', setting_data: merged },
        { params: { instituteId, settingKey: CENTRE_SETTING_KEY } }
    );
    return readCentreSettings(merged);
};

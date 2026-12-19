import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';

const SETTING_KEY = 'AI_CALLING_SETTING';
const GET_URL = `${BASE_URL}/admin-core-service/institute/setting/v1/get`;

/** The server's fallback when no timezone is set (CallingWindowUtil.resolveZone). */
export const DEFAULT_AI_CALLING_TIMEZONE = 'Asia/Kolkata';

/** One calling window: "HH:mm" (24h) in the AI calling timezone. */
export interface AiCallingShift {
    start: string;
    end: string;
}

interface AiCallingSettingsSlice {
    showInLeadList: boolean;
    timezone: string | null;
    callingShifts: AiCallingShift[];
}

/** One cached read of the AI calling setting, shared by the hooks below. */
function useAiCallingSettingsSlice() {
    return useQuery({
        queryKey: ['ai-calling-settings-slice'],
        queryFn: async (): Promise<AiCallingSettingsSlice> => {
            const instituteId = getCurrentInstituteId();
            const res = await authenticatedAxiosInstance({
                method: 'GET',
                url: GET_URL,
                params: { instituteId, settingKey: SETTING_KEY },
            });
            // `/get` returns a SettingDto shape: { key, name, data }.
            const data = res.data?.data;
            return {
                showInLeadList: Boolean(data?.showInLeadList),
                timezone: typeof data?.timezone === 'string' ? data.timezone : null,
                callingShifts: Array.isArray(data?.callingShifts)
                    ? data.callingShifts.filter(
                          (s: unknown): s is AiCallingShift =>
                              !!s &&
                              typeof (s as AiCallingShift).start === 'string' &&
                              typeof (s as AiCallingShift).end === 'string'
                      )
                    : [],
            };
        },
        staleTime: 5 * 60 * 1000,
    });
}

/**
 * Whether the manual "AI call" robot button should appear in lead lists. Driven by
 * the `showInLeadList` toggle in Settings → AI Calling, and deliberately separate
 * from the master `enabled` flag — hiding the button never stops the automated AI
 * workflows. Defaults to false (button hidden) until an admin turns it on.
 */
export function useAiCallButtonEnabled(): boolean {
    const { data } = useAiCallingSettingsSlice();
    return data?.showInLeadList ?? false;
}

/**
 * The windows AI calls may dial in (Settings → AI Calling), in the AI calling
 * timezone. Empty = no restriction, which is also how the server reads it.
 */
export function useAiCallingShifts(): AiCallingShift[] {
    const { data } = useAiCallingSettingsSlice();
    return data?.callingShifts ?? EMPTY_SHIFTS;
}

const EMPTY_SHIFTS: AiCallingShift[] = [];

/**
 * The timezone AI calls are timed in (Settings → AI Calling). Calling hours and
 * scheduled campaigns are both read in this zone, whatever the admin's browser uses.
 * Falls back to the server's default when unset or not a zone the browser knows.
 */
export function useAiCallingTimezone(): string {
    const { data } = useAiCallingSettingsSlice();
    const tz = data?.timezone?.trim();
    if (!tz) return DEFAULT_AI_CALLING_TIMEZONE;
    try {
        new Intl.DateTimeFormat('en-US', { timeZone: tz });
        return tz;
    } catch {
        return DEFAULT_AI_CALLING_TIMEZONE;
    }
}

import { beforeEach, describe, expect, it, vi } from 'vitest';

const http = vi.hoisted(() => Object.assign(vi.fn(), { post: vi.fn() }));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: http }));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst' }));

import { normalizeAiCallbackAlerts, saveAiCallbackAlerts } from '../engagement-settings';

describe('AI callback alerts (mirrors AiCallbackAlertSettings on the server)', () => {
    beforeEach(() => {
        vi.clearAllMocks();
    });

    it('tells everyone when nothing is saved or the value is malformed', () => {
        const all = { admins: true, counsellor: true };
        expect(normalizeAiCallbackAlerts(undefined)).toEqual(all);
        expect(normalizeAiCallbackAlerts({ roles: 'ADMIN' })).toEqual(all);
    });

    it('reads roles, and an empty list means nobody', () => {
        expect(normalizeAiCallbackAlerts({ roles: [] })).toEqual({
            admins: false,
            counsellor: false,
        });
        expect(normalizeAiCallbackAlerts({ roles: [' counsellor '] })).toEqual({
            admins: false,
            counsellor: true,
        });
    });

    it('saves an empty list for nobody and keeps every other key', async () => {
        http.mockResolvedValue({
            data: {
                data: {
                    dailyItemCap: 7,
                    planningNudge: { enabled: true },
                    aiCallbackAlerts: { mutedUserIds: ['u1'] },
                },
            },
        });
        await saveAiCallbackAlerts({ admins: false, counsellor: false });
        expect(http.post.mock.calls[0]?.[1].setting_data).toMatchObject({
            dailyItemCap: 7,
            planningNudge: { enabled: true },
            aiCallbackAlerts: { mutedUserIds: ['u1'], roles: [] },
        });
    });

    it('saves nothing when the current settings cannot be read', async () => {
        http.mockRejectedValue(new Error('network'));
        await expect(saveAiCallbackAlerts({ admins: false, counsellor: false })).rejects.toThrow();
        expect(http.post).not.toHaveBeenCalled();
    });
});

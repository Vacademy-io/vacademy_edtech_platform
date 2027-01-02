import { describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: { get: vi.fn(), post: vi.fn() } }));

import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import {
    CENTRE_SETTINGS_DEFAULTS,
    clampDiscountPercent,
    mergeCentreSettings,
    readCentreSettings,
    saveCentreSettings,
} from './centre-settings';

const http = authenticatedAxiosInstance as unknown as {
    get: ReturnType<typeof vi.fn>;
    post: ReturnType<typeof vi.fn>;
};

describe('readCentreSettings', () => {
    it('gives the defaults for a setting that was never saved', () => {
        expect(readCentreSettings(null)).toEqual(CENTRE_SETTINGS_DEFAULTS);
        expect(readCentreSettings(undefined)).toEqual(CENTRE_SETTINGS_DEFAULTS);
        expect(readCentreSettings('nonsense')).toEqual(CENTRE_SETTINGS_DEFAULTS);
        expect(readCentreSettings([])).toEqual(CENTRE_SETTINGS_DEFAULTS);
    });

    it('lets the fee-plan switch follow collection until it is saved on its own', () => {
        expect(readCentreSettings({ centreCollection: true }).centreFeePlanEnrolment).toBe(true);
        expect(readCentreSettings({ centreCollection: false }).centreFeePlanEnrolment).toBe(false);
        expect(
            readCentreSettings({ centreCollection: true, centreFeePlanEnrolment: null })
                .centreFeePlanEnrolment
        ).toBe(true);
        expect(
            readCentreSettings({ centreCollection: true, centreFeePlanEnrolment: false })
                .centreFeePlanEnrolment
        ).toBe(false);
    });

    it('reads the discount limit as a number between 0 and 100', () => {
        expect(
            readCentreSettings({ centreMaxDiscountPercent: 12.5 }).centreMaxDiscountPercent
        ).toBe(12.5);
        expect(
            readCentreSettings({ centreMaxDiscountPercent: '15' }).centreMaxDiscountPercent
        ).toBe(15);
        expect(clampDiscountPercent(-4)).toBe(0);
        expect(clampDiscountPercent(250)).toBe(100);
        expect(clampDiscountPercent('abc')).toBe(0);
        expect(clampDiscountPercent(undefined)).toBe(0);
    });
});

describe('mergeCentreSettings', () => {
    const values = {
        scopeFinanceToCentre: true,
        centreCollection: true,
        centreMaxDiscountPercent: 10,
        centreFeePlanEnrolment: false,
    };

    it('keeps every key this screen does not know', () => {
        const stored = {
            scopeFinanceToCentre: false,
            somethingElse: { nested: [1, 2, 3] },
            futureFlag: true,
        };
        expect(mergeCentreSettings(stored, values)).toEqual({
            somethingElse: { nested: [1, 2, 3] },
            futureFlag: true,
            ...values,
        });
    });

    it('does not change the stored object', () => {
        const stored = { futureFlag: true, centreCollection: false };
        mergeCentreSettings(stored, values);
        expect(stored).toEqual({ futureFlag: true, centreCollection: false });
    });

    it('starts from nothing when the setting was never saved', () => {
        expect(mergeCentreSettings(null, values)).toEqual(values);
        expect(mergeCentreSettings('broken', values)).toEqual(values);
    });

    it('clamps the discount limit', () => {
        expect(
            mergeCentreSettings({}, { ...values, centreMaxDiscountPercent: 140 })
                .centreMaxDiscountPercent
        ).toBe(100);
        expect(
            mergeCentreSettings({}, { ...values, centreMaxDiscountPercent: Number.NaN })
                .centreMaxDiscountPercent
        ).toBe(0);
    });
});

describe('saveCentreSettings', () => {
    const values = {
        scopeFinanceToCentre: true,
        centreCollection: false,
        centreMaxDiscountPercent: 5,
        centreFeePlanEnrolment: false,
    };

    it('reads the latest stored value and sends it back with only its own keys replaced', async () => {
        http.get.mockReset().mockResolvedValue({
            data: {
                key: 'CENTRE_SETTING',
                name: 'x',
                data: { keepMe: 'yes', centreCollection: true },
            },
        });
        http.post.mockReset().mockResolvedValue({ data: 'ok' });

        await saveCentreSettings('inst-1', values);

        expect(http.get).toHaveBeenCalledTimes(1);
        expect(http.get.mock.calls[0]?.[1]).toEqual({
            params: { instituteId: 'inst-1', settingKey: 'CENTRE_SETTING' },
        });
        const [, body, config] = http.post.mock.calls[0] ?? [];
        expect(body.setting_data).toEqual({ keepMe: 'yes', ...values });
        expect(typeof body.setting_name).toBe('string');
        expect(config).toEqual({ params: { instituteId: 'inst-1', settingKey: 'CENTRE_SETTING' } });
    });

    it('saves nothing when the stored value cannot be read', async () => {
        http.get.mockReset().mockRejectedValue(new Error('network'));
        http.post.mockReset();
        await expect(saveCentreSettings('inst-1', values)).rejects.toThrow('network');
        expect(http.post).not.toHaveBeenCalled();
    });

    it('treats an empty answer as never saved', async () => {
        http.get.mockReset().mockResolvedValue({ data: '' });
        http.post.mockReset().mockResolvedValue({ data: 'ok' });
        await saveCentreSettings('inst-1', values);
        expect(http.post.mock.calls[0]?.[1].setting_data).toEqual(values);
    });
});

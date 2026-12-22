import { describe, expect, it } from 'vitest';

import { mergeDisplayWithDefaults } from './display-settings';
import {
    ADMIN_DISPLAY_SETTINGS_KEY,
    TEACHER_DISPLAY_SETTINGS_KEY,
    type DisplaySettingsData,
} from '@/types/display-settings';

/**
 * The Login Sessions tab (IP, device, place of each login) is on for the admin role by default
 * and off for teacher and custom roles. A blob saved before the flag existed falls through to the
 * role's default; an explicit choice is kept.
 */
const tabFor = (role: string, incoming?: Partial<DisplaySettingsData>): boolean | undefined =>
    mergeDisplayWithDefaults(incoming, role as never).studentSideView?.loginSessionsTab;

const savedBeforeTheFlag = (): Partial<DisplaySettingsData> =>
    ({
        studentSideView: { overviewTab: true, coursesTab: true },
    }) as unknown as Partial<DisplaySettingsData>;

describe('loginSessionsTab default', () => {
    it('is on for admin with nothing saved', () => {
        expect(tabFor(ADMIN_DISPLAY_SETTINGS_KEY)).toBe(true);
    });

    it('is on for admin when the saved settings pre-date the flag', () => {
        expect(tabFor(ADMIN_DISPLAY_SETTINGS_KEY, savedBeforeTheFlag())).toBe(true);
    });

    it('is off for teacher and custom roles', () => {
        expect(tabFor(TEACHER_DISPLAY_SETTINGS_KEY)).toBe(false);
        expect(tabFor(TEACHER_DISPLAY_SETTINGS_KEY, savedBeforeTheFlag())).toBe(false);
        expect(tabFor('CUSTOM_ROLE_DISPLAY_SETTINGS_x')).toBe(false);
    });

    it('keeps an explicit choice', () => {
        const off = {
            studentSideView: { loginSessionsTab: false },
        } as unknown as Partial<DisplaySettingsData>;
        const on = {
            studentSideView: { loginSessionsTab: true },
        } as unknown as Partial<DisplaySettingsData>;
        expect(tabFor(ADMIN_DISPLAY_SETTINGS_KEY, off)).toBe(false);
        expect(tabFor(TEACHER_DISPLAY_SETTINGS_KEY, on)).toBe(true);
    });
});

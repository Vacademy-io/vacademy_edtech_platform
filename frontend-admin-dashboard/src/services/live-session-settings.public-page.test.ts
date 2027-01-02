import { beforeEach, describe, expect, it, vi } from 'vitest';

const get = vi.fn();
vi.mock('@/lib/auth/axiosInstance', () => ({
    default: { get: (...args: unknown[]) => get(...args), post: vi.fn() },
}));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst1' }));

import {
    DEFAULT_LIVE_SESSION_SETTINGS,
    getLiveSessionSettings,
    normalizePublicPage,
} from './live-session-settings';

describe('publicPage setting', () => {
    beforeEach(() => get.mockReset());

    it('defaults to the unchanged page', () => {
        expect(DEFAULT_LIVE_SESSION_SETTINGS.publicPage).toEqual({ mode: 'default' });
    });

    it('reads a document saved before the setting existed as the default page', async () => {
        get.mockResolvedValue({ data: { feedbackEnabled: false } });
        const settings = await getLiveSessionSettings();
        expect(settings.feedbackEnabled).toBe(false);
        expect(settings.publicPage).toEqual({ mode: 'default' });
    });

    it('keeps a saved publicPage when the document is loaded again', async () => {
        const saved = {
            mode: 'builtin',
            templateId: 'long-read',
            labels: { register_heading: 'Join us' },
        };
        get.mockResolvedValue({ data: { publicPage: saved } });
        const settings = await getLiveSessionSettings();
        expect(settings.publicPage).toEqual(saved);
    });

    it('keeps custom html, css and site fields', () => {
        expect(
            normalizePublicPage({
                mode: 'custom',
                customHtml: '<div></div>',
                customCss: '.a{}',
                siteTag: 'main',
                pageRoute: 'live',
            })
        ).toEqual({
            mode: 'custom',
            customHtml: '<div></div>',
            customCss: '.a{}',
            siteTag: 'main',
            pageRoute: 'live',
        });
    });

    it('drops blank labels and falls back to the default page for an unknown mode', () => {
        expect(
            normalizePublicPage({ mode: 'builtin', labels: { about: '  ', entry: 'Fee' } }).labels
        ).toEqual({ entry: 'Fee' });
        expect(normalizePublicPage({ mode: 'sparkly' })).toEqual({ mode: 'default' });
        expect(normalizePublicPage(null)).toEqual({ mode: 'default' });
        expect(normalizePublicPage('builtin')).toEqual({ mode: 'default' });
    });
});

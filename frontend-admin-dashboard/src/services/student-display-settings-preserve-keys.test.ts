import { beforeEach, describe, expect, it, vi } from 'vitest';

const get = vi.fn();
const post = vi.fn();
vi.mock('@/lib/auth/axiosInstance', () => ({
    default: {
        get: (...a: unknown[]) => get(...a),
        post: (...a: unknown[]) => post(...a),
    },
}));
vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));
vi.mock('@/constants/urls', () => ({ BASE_URL: 'http://x' }));

import {
    fetchStudentDisplaySettingsForEdit,
    getStudentDisplaySettingsFromCache,
    saveStudentDisplaySettings,
} from './student-display-settings';

/**
 * The editor loads the saved setting, fills in defaults, and saves the whole
 * object back. Anything the load step left out was deleted by the next Save.
 */
// The test environment has no localStorage; the service only needs these three.
const store = new Map<string, string>();
vi.stubGlobal('localStorage', {
    getItem: (key: string) => store.get(key) ?? null,
    setItem: (key: string, value: string) => void store.set(key, value),
    removeItem: (key: string) => void store.delete(key),
});

const serve = (data: unknown) => get.mockResolvedValue({ data: { data } });

const savedBlob = () =>
    (post.mock.calls[0]![1] as { setting_data: Record<string, unknown> }).setting_data;

describe('student display settings: load, edit, save', () => {
    beforeEach(() => {
        get.mockReset();
        post.mockReset();
        post.mockResolvedValue({});
        store.clear();
    });

    it('keeps top-level keys the editor does not know about', async () => {
        const futureBlock = { enabled: true, nested: { list: [1, 2, 3] } };
        serve({
            ui: { type: 'play' },
            somethingNew: futureBlock,
            aFlag: false,
            aNullValue: null,
        });

        const loaded = await fetchStudentDisplaySettingsForEdit();
        // An edit the page makes: spread the loaded object, change one known key.
        const edited = { ...loaded, postLoginRedirectRoute: '/study-library' };
        await saveStudentDisplaySettings(edited);

        const saved = savedBlob();
        expect(saved.somethingNew).toEqual(futureBlock);
        expect(saved.aFlag).toBe(false);
        expect(saved).toHaveProperty('aNullValue', null);
        expect(saved.postLoginRedirectRoute).toBe('/study-library');
        expect((saved.ui as { type: string }).type).toBe('play');
    });

    it('keeps unknown keys through the local cache as well', async () => {
        serve({ somethingNew: { a: 1 } });
        await fetchStudentDisplaySettingsForEdit();

        const cached = getStudentDisplaySettingsFromCache() as unknown as Record<string, unknown>;
        expect(cached.somethingNew).toEqual({ a: 1 });
    });

    it('keeps a saved fees.visible = true, and anything else stored under fees', async () => {
        serve({ fees: { visible: true, somethingElse: 'kept' } });

        const loaded = await fetchStudentDisplaySettingsForEdit();
        expect(loaded.fees.visible).toBe(true);
        await saveStudentDisplaySettings(loaded);

        expect(savedBlob().fees).toEqual({ visible: true, somethingElse: 'kept' });
    });

    it('fees is off when never saved, and only an exact true turns it on', async () => {
        serve({ ui: { type: 'default' } });
        expect((await fetchStudentDisplaySettingsForEdit()).fees).toEqual({ visible: false });

        serve({ fees: { visible: 'true' } });
        expect((await fetchStudentDisplaySettingsForEdit()).fees.visible).toBe(false);

        serve(null);
        expect((await fetchStudentDisplaySettingsForEdit()).fees).toEqual({ visible: false });
    });

    it('does not turn a missing layout into a saved key', async () => {
        serve({ ui: { type: 'default' } });
        const loaded = await fetchStudentDisplaySettingsForEdit();
        expect(loaded).not.toHaveProperty('layout');
    });
});

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const request = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn(), delete: vi.fn() }));

vi.mock('@/lib/auth/axiosInstance', () => ({ default: request }));

import {
    readCachedKey,
    resolveVimotionApiKey,
    writeCachedKey,
} from '@/features/vimotion/dashboard/hooks/useVimotionApiKey';
import { getFirstAvailableFullKey, keyHint, listUsableApiKeys, storeFullApiKey } from './api-keys';

const HELD = `vac_live_${'a1'.repeat(16)}`;
const MADE = `vac_live_${'b2'.repeat(16)}`;
const OTHER = `vac_live_${'c3'.repeat(16)}`;
const listed = (id: string, key: string) => ({ id, name: id, key: keyHint(key), status: 'active' });

beforeEach(() => {
    const held = new Map<string, string>();
    vi.stubGlobal('localStorage', {
        getItem: (name: string) => held.get(name) ?? null,
        setItem: (name: string, value: string) => held.set(name, value),
        removeItem: (name: string) => held.delete(name),
    });
    vi.clearAllMocks();
    request.post.mockResolvedValue({ data: { id: 'new', name: 'new', key: MADE, status: 'active' } });
});

afterEach(() => vi.unstubAllGlobals());

describe('the studio key', () => {
    it('is kept while the service lists it', async () => {
        writeCachedKey('i1', HELD);
        request.get.mockResolvedValue({ data: [listed('x', OTHER), listed('held', HELD)] });

        expect(await resolveVimotionApiKey('i1')).toBe(HELD);
        expect(request.post).not.toHaveBeenCalled();
    });

    it('is replaced once the service no longer lists it', async () => {
        writeCachedKey('i1', HELD);
        request.get.mockResolvedValue({ data: [listed('x', OTHER)] });

        expect(await resolveVimotionApiKey('i1')).toBe(MADE);
        expect(readCachedKey('i1')).toBe(MADE);
    });

    it('is kept when the list cannot be read', async () => {
        writeCachedKey('i1', HELD);
        request.get.mockRejectedValue(new Error('offline'));

        expect(await resolveVimotionApiKey('i1')).toBe(HELD);
        expect(request.post).not.toHaveBeenCalled();
    });

    it('is made when the browser holds none', async () => {
        expect(await resolveVimotionApiKey('i1')).toBe(MADE);
        expect(request.get).not.toHaveBeenCalled();
    });
});

describe('listUsableApiKeys', () => {
    it('returns the list as it is when the browser holds one of the keys', async () => {
        storeFullApiKey('held', HELD);
        request.get.mockResolvedValue({ data: [listed('held', HELD)] });

        const keys = await listUsableApiKeys('i1');

        expect(getFirstAvailableFullKey(keys)).toBe(HELD);
        expect(request.post).not.toHaveBeenCalled();
    });

    it('makes a key when the ones the browser holds are no longer listed', async () => {
        storeFullApiKey('gone', HELD);
        request.get
            .mockResolvedValueOnce({ data: [listed('x', OTHER)] })
            .mockResolvedValueOnce({ data: [listed('x', OTHER), listed('new', MADE)] });

        expect(getFirstAvailableFullKey(await listUsableApiKeys('i1'))).toBe(MADE);
    });
});

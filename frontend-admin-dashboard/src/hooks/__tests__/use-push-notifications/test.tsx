import { beforeEach, describe, expect, it, vi } from 'vitest';
import { act, renderHook, waitFor } from '@testing-library/react';

let user: string | null = null;
const post = vi.fn<(...args: unknown[]) => Promise<{ data: unknown }>>(async () => ({ data: {} }));
vi.mock('@/lib/auth/axiosInstance', () => ({
    default: { post: (...a: unknown[]) => post(...a) },
}));
vi.mock('@/utils/userDetails', () => ({ getUserId: () => user }));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst-1' }));
vi.mock('@/lib/auth/sessionUtility', () => ({ getTokenFromCookie: () => 'jwt' }));
vi.mock('@/services/firebase-config', () => ({
    messagingReady: Promise.resolve(true),
    getFirebaseToken: async () => 'fcm-token',
    onFirebaseMessage: () => () => {},
    registerPushServiceWorker: async () => null,
    requestNotificationPermission: async () => {
        (Notification as unknown as { permission: string }).permission = 'granted';
        return 'granted';
    },
}));

const load = async (permission: string) => {
    vi.resetModules();
    vi.stubGlobal('Notification', { permission });
    return import('@/hooks/usePushNotifications');
};
const saved = () => post.mock.calls.map((c) => (c[1] as { userId: string }).userId);

describe('saving this browser for push', () => {
    beforeEach(() => {
        user = null;
        post.mockClear();
        post.mockImplementation(async () => ({ data: {} }));
    });

    it('registers after login without a page load, once per person', async () => {
        const { usePushNotifications } = await load('granted');
        const { rerender } = renderHook(({ p }) => usePushNotifications(p), {
            initialProps: { p: '/login' },
        });
        await act(async () => {});
        expect(post).not.toHaveBeenCalled();

        user = 'asha';
        rerender({ p: '/dashboard' });
        await waitFor(() => expect(saved()).toEqual(['asha']));
        rerender({ p: '/settings' });
        await act(async () => {});
        expect(saved()).toEqual(['asha']);

        user = 'vikram';
        rerender({ p: '/dashboard' });
        await waitFor(() => expect(saved()).toEqual(['asha', 'vikram']));
    });

    it('says "on" only when the server has it, and the button retries', async () => {
        user = 'asha';
        post.mockRejectedValueOnce(new Error('down'));
        const { usePushDevice } = await load('granted');
        const { result } = renderHook(() => usePushDevice());
        await act(async () => expect(await result.current.turnOn()).toBe('failed'));
        expect(result.current.status).toBe('failed');
        await act(async () => expect(await result.current.turnOn()).toBe('on'));
        expect(result.current.status).toBe('on');
    });

    it('asks for permission only from the button', async () => {
        user = 'asha';
        const { usePushNotifications, usePushDevice } = await load('default');
        const { result } = renderHook(() => {
            usePushNotifications('/dashboard');
            return usePushDevice();
        });
        await waitFor(() => expect(result.current.status).toBe('off'));
        expect(post).not.toHaveBeenCalled();
        await act(async () => expect(await result.current.turnOn()).toBe('on'));
    });

    it('logging out releases the browser, and the same person is saved again next time', async () => {
        user = 'asha';
        const fetchMock = vi.fn<(...args: unknown[]) => Promise<Response>>(
            async () => new Response()
        );
        vi.stubGlobal('fetch', fetchMock);
        const { usePushDevice, releasePushDevice } = await load('granted');
        const { result } = renderHook(() => usePushDevice());
        await act(async () => void (await result.current.turnOn()));
        await act(async () => releasePushDevice());
        expect(String(fetchMock.mock.calls[0]?.[0])).toContain('/deactivate?token=fcm-token');
        await act(async () => void (await result.current.turnOn()));
        expect(saved()).toEqual(['asha', 'asha']);
    });
});

import { beforeEach, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import PushNotificationSettings from '@/routes/settings/-components/PushNotificationSettings';

const SETTINGS = {
    saved: false,
    ready: true,
    enabled: true,
    quiet_enabled: true,
    quiet_start: '21:00',
    quiet_end: '08:00',
    timezone: 'Asia/Kolkata',
    use_cases: [
        {
            key: 'CLASS_LIVE',
            audience: 'LEARNER',
            group: 'CLASSES',
            on: true,
            default_on: true,
            ignores_quiet_hours: true,
        },
        {
            key: 'DOUBT_RAISED',
            audience: 'STAFF',
            group: 'TEACHING',
            on: true,
            default_on: true,
            ignores_quiet_hours: false,
        },
    ],
};
const get = vi.fn<(...args: unknown[]) => Promise<{ data: unknown }>>(async () => ({
    data: structuredClone(SETTINGS),
}));
const post = vi.fn<(...args: unknown[]) => Promise<{ data: unknown }>>(async () => ({
    data: { ...structuredClone(SETTINGS), saved: true },
}));
vi.mock('@/lib/auth/axiosInstance', () => ({
    default: { get: (...a: unknown[]) => get(...a), post: (...a: unknown[]) => post(...a) },
}));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst-1' }));
vi.mock('@/components/common/notifications/PushDeviceRow', () => ({ PushDeviceRow: () => null }));

beforeEach(() => post.mockClear());

it('saves the suggestion with the switch that was changed', async () => {
    render(
        <QueryClientProvider client={new QueryClient()}>
            <PushNotificationSettings />
        </QueryClientProvider>
    );
    const classLive = await waitFor(() => {
        const el = document.getElementById('push-CLASS_LIVE');
        expect(el).toBeTruthy();
        return el as HTMLElement;
    });
    fireEvent.click(classLive);
    fireEvent.click(screen.getByRole('button', { name: /^save$/i }));
    await waitFor(() => expect(post).toHaveBeenCalledTimes(1));
    expect(post.mock.calls[0]?.[0]).toContain('/push-settings/institute/inst-1');
    expect(post.mock.calls[0]?.[1]).toMatchObject({
        enabled: true,
        quiet_start: '21:00',
        switches: { CLASS_LIVE: false, DOUBT_RAISED: true },
    });
});

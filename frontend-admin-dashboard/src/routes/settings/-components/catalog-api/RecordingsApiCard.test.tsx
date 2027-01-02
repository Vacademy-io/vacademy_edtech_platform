import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';

// The real en text, so a key the card uses but the locale lacks shows as its raw path.
vi.mock('react-i18next', async () => {
    const en = (await import('../../../../../public/locales/en/settingsIntegration.json'))
        .default as Record<string, unknown>;
    const translate = (key: string, vars?: Record<string, unknown>) => {
        const value = key
            .split('.')
            .reduce<unknown>((acc, part) => (acc as Record<string, unknown>)?.[part], en);
        if (typeof value !== 'string') return key;
        return value.replace(/{{(\w+)}}/g, (_, name: string) => String(vars?.[name] ?? ''));
    };
    return { useTranslation: () => ({ t: translate }) };
});
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst-1' }));
vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }));

const http = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn(), delete: vi.fn() }));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: http }));

import { recordingsApiBase } from '../../-services/recordings-api';
import { RecordingsApiCard } from './RecordingsApiCard';

const renderCard = () =>
    render(
        <QueryClientProvider
            client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
        >
            <RecordingsApiCard />
        </QueryClientProvider>
    );

const row = { id: 'k1', name: 'App server', key_prefix: 'vak_class_ab1234', status: 'ACTIVE' };

describe('RecordingsApiCard', () => {
    beforeEach(() => {
        vi.clearAllMocks();
        http.get.mockResolvedValue({ data: [] });
    });

    it('asks only for recordings keys and shows how to call the API', async () => {
        renderCard();
        expect(await screen.findByText(/No keys yet/)).toBeInTheDocument();
        expect(http.get.mock.calls[0]?.[1]).toEqual({
            params: { instituteId: 'inst-1', product: 'live_classes' },
        });
        expect(
            screen.getByText(/https:\/\/api\.vacademy\.ai\/live-classes\/v1\/recordings/)
        ).toBeInTheDocument();
        expect(screen.queryByText(/recordingsApi\.|catalogApi\./)).not.toBeInTheDocument();
    });

    it('shows another installation its own backend', () => {
        expect(recordingsApiBase('https://api.example.com')).toBe(
            'https://api.example.com/admin-core-service/open/live-classes/v1'
        );
    });

    it('issues a live_classes key, shown once with the keep-it-secret note', async () => {
        const key = `vak_class_${'d'.repeat(48)}`;
        http.post.mockResolvedValue({ data: { ...row, key } });
        renderCard();
        fireEvent.click(await screen.findByRole('button', { name: /Create key/ }));
        const dialog = await screen.findByRole('dialog');
        fireEvent.change(within(dialog).getByPlaceholderText('e.g. School app server'), {
            target: { value: ' App server ' },
        });
        fireEvent.click(within(dialog).getByRole('button', { name: 'Create key' }));
        expect(await screen.findByText(key)).toBeInTheDocument();
        expect(http.post.mock.calls[0]?.[1]).toEqual({
            institute_id: 'inst-1',
            product: 'live_classes',
            name: 'App server',
            expires_at: null,
        });
        expect(screen.getByText(/Keep this key on your server/)).toBeInTheDocument();
        expect(screen.queryByText(/Safe to use in your website/)).not.toBeInTheDocument();
    });

    it('revokes a key after saying what stops working', async () => {
        http.get.mockResolvedValue({ data: [row] });
        http.delete.mockResolvedValue({ data: { revoked: true } });
        renderCard();
        fireEvent.click(await screen.findByRole('button', { name: 'Revoke' }));
        const confirm = await screen.findByRole('alertdialog');
        expect(within(confirm).getByText(/"App server" can no longer read/)).toBeInTheDocument();
        fireEvent.click(within(confirm).getByRole('button', { name: 'Revoke key' }));
        await waitFor(() => expect(http.delete).toHaveBeenCalledTimes(1));
    });
});

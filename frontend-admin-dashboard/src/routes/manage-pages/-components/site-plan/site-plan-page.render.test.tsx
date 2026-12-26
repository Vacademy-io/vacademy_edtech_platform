import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import en from '../../../../../public/locales/en/sitePlans.json';
import { SitePlanPage, plotKey } from './SitePlanPage';

const api = vi.hoisted(() => ({ get: vi.fn(), update: vi.fn() }));
vi.mock('react-i18next', () => ({
    useTranslation: () => ({
        t: (key: string, vars: Record<string, unknown> = {}) => {
            const text = key.split('.').reduce<any>((o, k) => o?.[k], en);
            if (typeof text !== 'string') throw new Error(`missing copy: ${key}`);
            return text.replace(/\{\{(\w+)\}\}/g, (_, k) => String(vars[k]));
        },
    }),
}));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst' }));
vi.mock('@/hooks/use-toast', () => ({ useToast: () => ({ toast: vi.fn() }) }));
vi.mock('@/stores/layout-container/useNavHeadingStore', () => {
    const store = { setNavHeading: () => {} };
    return { useNavHeadingStore: () => store };
});
vi.mock('../../-services/site-plan-service', async (orig) => ({
    ...(await orig<Record<string, unknown>>()),
    listSitePlans: async () => [{ id: 'p', name: 'Colony' }],
    getSitePlan: api.get,
    updatePlots: api.update,
}));

const plan = (b1: string) => ({
    id: 'p',
    name: 'Colony',
    drawing: {
        width: 100,
        height: 100,
        units: [
            { code: 'B-1', d: 'M0 0L9 0L9 9Z', x: 4, y: 4 },
            { code: 'B-2', d: 'M9 0L19 0L19 9Z', x: 14, y: 4 },
        ],
    },
    units: [
        { code: 'B-1', status: b1, dimensions: "23' × 40'", area_sqft: 920 },
        { code: 'B-2', status: 'BOOKED', note: 'Ramesh' },
    ],
});

const show = async () => {
    render(
        <QueryClientProvider client={new QueryClient()}>
            <SitePlanPage />
        </QueryClientProvider>
    );
    await screen.findByRole('checkbox', { name: /B-1/ });
};

describe('SitePlanPage', () => {
    beforeEach(() => {
        api.get.mockReset().mockResolvedValue(plan('ON_REQUEST'));
        api.update.mockReset().mockResolvedValue(plan('BOOKED'));
    });

    it('marks every picked plot, and only those, then shows the new status', async () => {
        await show();
        fireEvent.click(screen.getByRole('checkbox', { name: /B-1/ }));
        fireEvent.click(screen.getAllByRole('button', { name: 'Booked' }).at(-1)!);
        await waitFor(() =>
            expect(api.update).toHaveBeenCalledWith('inst', 'p', [{ code: 'B-1', status: 'BOOKED' }])
        );
        await screen.findByRole('checkbox', { name: /B-1.*Booked/ });
    });

    it('shows a plot’s saved note and sends only the note when it changes', async () => {
        await show();
        fireEvent.click(screen.getByRole('checkbox', { name: /B-2/ }));
        const box = screen.getByLabelText('Note') as HTMLTextAreaElement;
        expect(box.value).toBe('Ramesh');
        fireEvent.change(box, { target: { value: 'Suresh' } });
        fireEvent.click(screen.getByRole('button', { name: 'Save note' }));
        await waitFor(() =>
            expect(api.update).toHaveBeenCalledWith('inst', 'p', [{ code: 'B-2', note: 'Suresh' }])
        );
    });

    it('finds a plot however its number is typed', () => {
        expect(['b12', 'B 12', 'B-12'].map(plotKey)).toEqual(['B12', 'B12', 'B12']);
    });
});

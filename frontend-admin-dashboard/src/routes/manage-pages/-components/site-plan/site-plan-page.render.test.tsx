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

    it('sets one rate on every picked plot, and leaves differing rates alone until typed', async () => {
        const two = plan('AVAILABLE');
        api.get.mockResolvedValue({ ...two, units: [{ ...two.units[0], rate_per_sqft: 1400 }, two.units[1]] });
        await show();
        fireEvent.click(screen.getByRole('checkbox', { name: /B-1/ }));
        fireEvent.click(screen.getByRole('checkbox', { name: /B-2/ }));
        const saveRate = screen.getByRole('button', { name: 'Save rate' }) as HTMLButtonElement;
        expect(saveRate.disabled).toBe(true);
        fireEvent.change(screen.getByLabelText('Rate per sq ft (₹)'), { target: { value: '1450' } });
        fireEvent.click(saveRate);
        await waitFor(() =>
            expect(api.update).toHaveBeenCalledWith('inst', 'p', [
                { code: 'B-1', rate_per_sqft: 1450 },
                { code: 'B-2', rate_per_sqft: 1450 },
            ])
        );
    });

    it('reads and writes the two sides of a corner plot', async () => {
        const one = plan('AVAILABLE');
        api.get.mockResolvedValue({ ...one, units: [{ ...one.units[0], roads: 'W:9' }, one.units[1]] });
        await show();
        fireEvent.click(screen.getByRole('checkbox', { name: /B-1/ }));
        expect((screen.getByLabelText('Faces (front road)') as HTMLSelectElement).value).toBe('W');
        fireEvent.change(screen.getByLabelText('Second road, if a corner plot'), { target: { value: 'S' } });
        fireEvent.change(screen.getAllByLabelText('Width in m')[1]!, { target: { value: '12' } });
        fireEvent.click(screen.getByRole('button', { name: 'Save facing' }));
        await waitFor(() =>
            expect(api.update).toHaveBeenCalledWith('inst', 'p', [{ code: 'B-1', roads: 'W:9,S:12' }])
        );
    });

    it('finds a plot however its number is typed', () => {
        expect(['b12', 'B 12', 'B-12'].map(plotKey)).toEqual(['B12', 'B12', 'B12']);
    });
});

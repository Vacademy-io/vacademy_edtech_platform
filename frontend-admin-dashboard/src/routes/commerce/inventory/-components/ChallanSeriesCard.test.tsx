/** A shop with only the stock feature can close and reopen its challan numbering (to change the prefix). */
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const state = vi.hoisted(() => ({ admin: false }));

vi.mock('react-i18next', async () => {
    const { localeT } = await import('@/routes/commerce/-shared/en-t');
    const t = localeT('en');
    return { useTranslation: () => ({ t, i18n: { language: 'en' } }) };
});
vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));
vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }));
vi.mock('../-shared/inventory-api', () => ({
    addChallanSeries: vi.fn(async () => undefined),
    setChallanSeriesStatus: vi.fn(async () => undefined),
}));
vi.mock('../-shared/inventory-hooks', () => ({
    useInventoryAccess: () => ({ enabled: true, isManager: true, isAdmin: state.admin, seesCost: true }),
    useInvalidateInventory: () => vi.fn(),
    useChallanSeries: () => ({
        isLoading: false,
        isError: false,
        isSuccess: true,
        data: [
            { id: 'dc-1', prefix: 'DC', location_id: 'loc-1', financial_year: '2026-27', status: 'ACTIVE', next_number_preview: 'DC2627-00004' },
            { id: 'dc-2', prefix: 'DO', location_id: 'loc-1', financial_year: '2026-27', status: 'CLOSED', next_number_preview: 'DO2627-00009' },
            { id: 'dc-3', prefix: 'DA', location_id: null, financial_year: '2026-27', status: 'ACTIVE', next_number_preview: 'DA2627-00001' },
        ],
    }),
}));

import * as api from '../-shared/inventory-api';
import { ChallanSeriesCard } from './ChallanSeriesCard';

const places = [{ id: 'loc-1', code: 'ST', name: 'Store' }] as never;

describe('ChallanSeriesCard', () => {
    beforeEach(() => {
        state.admin = false;
        vi.mocked(api.setChallanSeriesStatus).mockClear();
    });

    it('a manager closes an active series and reopens a closed one of a place', async () => {
        render(<ChallanSeriesCard places={places} />);
        fireEvent.click(screen.getByRole('button', { name: 'Close' }));
        await waitFor(() => expect(api.setChallanSeriesStatus).toHaveBeenCalledWith('dc-1', 'CLOSED'));
        fireEvent.click(screen.getByRole('button', { name: 'Reopen' }));
        await waitFor(() => expect(api.setChallanSeriesStatus).toHaveBeenCalledWith('dc-2', 'ACTIVE'));
    });

    it('a series of every place has the button for an admin only', () => {
        const manager = render(<ChallanSeriesCard places={places} />);
        expect(screen.getAllByRole('button', { name: 'Close' })).toHaveLength(1);
        manager.unmount();
        state.admin = true;
        render(<ChallanSeriesCard places={places} />);
        expect(screen.getAllByRole('button', { name: 'Close' })).toHaveLength(2);
    });
});

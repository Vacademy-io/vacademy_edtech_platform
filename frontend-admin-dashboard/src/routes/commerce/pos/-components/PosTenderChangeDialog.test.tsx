/**
 * The tender change dialog records what the customer really paid, so it offers
 * all five modes, also ones the shop has since switched off for new sales.
 */
import type { ReactNode } from 'react';
import { render, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const state = vi.hoisted(() => ({ tenders: undefined as unknown }));

vi.mock('react-i18next', () => ({
    useTranslation: () => ({ t: (key: string) => key, i18n: { language: 'en' } }),
}));
vi.mock('sonner', () => ({ toast: { success: vi.fn() } }));
vi.mock('@/components/design-system/dialog', () => ({
    MyDialog: ({ open, children, footer }: { open: boolean; children: ReactNode; footer?: ReactNode }) =>
        open ? (
            <div>
                {children}
                {footer}
            </div>
        ) : null,
}));
vi.mock('@/components/design-system/button', () => ({
    MyButton: ({ children }: { children: ReactNode }) => <button type="button">{children}</button>,
}));
vi.mock('../-shared/pos-hooks', () => ({
    useChangeTender: () => ({ mutateAsync: vi.fn() }),
    usePosSettings: () => ({ data: state.tenders === undefined ? undefined : { tenders: state.tenders } }),
}));
vi.mock('./PosPinGate', () => ({ usePinWrite: () => ({ run: vi.fn() }) }));
vi.mock('./pos-ui', () => ({
    PosErrorNotice: () => null,
    PosField: ({ children }: { children: ReactNode }) => <div>{children}</div>,
    posInputClass: '',
    rupees: (value: number) => String(value),
}));

import { PosTenderChangeDialog } from './PosTenderChangeDialog';

const tender = { id: 't1', mode: 'CASH', amount: 100, reference: null, status: 'ACTIVE', cash_tendered: null };

const renderDialog = () =>
    render(
        <PosTenderChangeDialog
            orderId="o1"
            tender={tender}
            registerId="r1"
            onOpenChange={() => undefined}
            onDone={() => undefined}
        />
    );

const offered = () => screen.getAllByRole('radio').map((radio) => radio.textContent);

describe('PosTenderChangeDialog', () => {
    beforeEach(() => {
        state.tenders = undefined;
    });

    it('offers all five modes with no shop settings', () => {
        renderDialog();
        expect(offered()).toEqual([
            'orders.tender.CASH',
            'orders.tender.UPI',
            'orders.tender.CARD',
            'orders.tender.BANK_TRANSFER',
            'orders.tender.CHEQUE',
        ]);
    });

    it('still offers a mode the shop switched off, because the change records what was paid', () => {
        state.tenders = ['CASH', 'CHEQUE'];
        renderDialog();
        expect(offered()).toEqual([
            'orders.tender.CASH',
            'orders.tender.UPI',
            'orders.tender.CARD',
            'orders.tender.BANK_TRANSFER',
            'orders.tender.CHEQUE',
        ]);
        const checked = screen.getAllByRole('radio').find((radio) => radio.getAttribute('aria-checked') === 'true');
        expect(checked?.textContent).toBe('orders.tender.UPI');
    });
});

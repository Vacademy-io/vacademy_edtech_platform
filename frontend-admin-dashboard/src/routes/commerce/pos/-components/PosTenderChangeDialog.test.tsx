/**
 * Settings build (lane Z, from lane P's open point): the tender change dialog
 * offers only the payment modes the shop has on; not loaded = all five.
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

    it('offers all five modes while the shop settings are not loaded', () => {
        renderDialog();
        expect(offered()).toEqual([
            'orders.tender.CASH',
            'orders.tender.UPI',
            'orders.tender.CARD',
            'orders.tender.BANK_TRANSFER',
            'orders.tender.CHEQUE',
        ]);
    });

    it('hides the modes the shop switched off and starts on an allowed one', () => {
        state.tenders = ['CASH', 'CHEQUE'];
        renderDialog();
        expect(offered()).toEqual(['orders.tender.CASH', 'orders.tender.CHEQUE']);
        const checked = screen.getAllByRole('radio').find((radio) => radio.getAttribute('aria-checked') === 'true');
        expect(checked?.textContent).toBe('orders.tender.CHEQUE');
    });
});

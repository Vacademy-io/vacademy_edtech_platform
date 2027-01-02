import { describe, expect, it } from 'vitest';
import { NO_CHECKOUT_TAX, readCheckoutTax, taxBreakup } from './checkout-tax';

const settings = (data: Record<string, unknown>) => ({ setting: { INVOICE_SETTING: { data } } });
const gst = [
    { label: 'CGST', rate: 9 },
    { label: 'SGST', rate: 9 },
];

describe('readCheckoutTax', () => {
    it('is off unless the setting is on', () => {
        expect(readCheckoutTax(settings({ country: { taxComponents: gst } }))).toEqual(NO_CHECKOUT_TAX);
        expect(readCheckoutTax(settings({ addTaxAtCheckout: false, country: { taxComponents: gst } }))).toEqual(NO_CHECKOUT_TAX);
        expect(readCheckoutTax(null)).toEqual(NO_CHECKOUT_TAX);
        expect(readCheckoutTax({})).toEqual(NO_CHECKOUT_TAX);
    });

    it('reads the components and skips ones without a usable rate', () => {
        const tax = readCheckoutTax(
            settings({
                addTaxAtCheckout: true,
                country: { taxComponents: [...gst, { label: 'X', rate: 'abc' }, { label: '', rate: 5 }, { label: 'Y', rate: 0 }] },
            }),
        );
        expect(tax.components).toEqual(gst);
    });
});

describe('taxBreakup', () => {
    const tax = { components: gst };

    it('adds the tax on top: 201 becomes 237.18', () => {
        expect(taxBreakup(201, tax)).toEqual({
            net: 201,
            lines: [
                { label: 'CGST', rate: 9, amount: 18.09 },
                { label: 'SGST', rate: 9, amount: 18.09 },
            ],
            total: 237.18,
        });
    });

    it('lines always add up to the total, the last one taking the remainder', () => {
        for (const net of [51, 121, 151, 251, 401, 551, 1001, 1500, 33.33]) {
            const b = taxBreakup(net, tax)!;
            const sum = b.lines.reduce((s, l) => s + l.amount, 0);
            expect(Math.round((net + sum) * 100)).toBe(Math.round(b.total * 100));
        }
    });

    it('is null for nothing to pay or no tax', () => {
        expect(taxBreakup(0, tax)).toBeNull();
        expect(taxBreakup(201, NO_CHECKOUT_TAX)).toBeNull();
    });
});

import { describe, expect, it } from 'vitest';
import { type SetupInputs, buildSetupChecklist, setupProgress } from './setup-checklist';

const base: SetupInputs = {
    taxSettings: undefined,
    locations: undefined,
    taxClasses: undefined,
    hasPin: undefined,
};

const statusOf = (inputs: Partial<SetupInputs>) =>
    Object.fromEntries(
        buildSetupChecklist({ ...base, ...inputs }).map((item) => [item.id, item.status])
    );

const setup = (status: string, tendersOn: string[] = ['CASH']) => ({
    online: { status },
    pos: { tenders_on: tendersOn },
});

describe('setup checklist items 5 to 8', () => {
    it('items 5 to 8 link to their settings pages; none is coming soon', () => {
        const items = buildSetupChecklist(base);
        const byId = Object.fromEntries(items.map((item) => [item.id, item]));
        expect(byId.shipping?.to).toBe('/commerce/settings/shipping');
        expect(byId.payments?.to).toBe('/commerce/settings/payments');
        expect(byId.documentSeries?.to).toBe('/commerce/settings/documents');
        expect(byId.labels?.to).toBe('/commerce/settings/labels');
        expect(
            items.filter((item) => item.status === 'COMING_SOON').map((item) => item.id)
        ).toEqual([]);
    });

    it('not loaded = could not check, never to do', () => {
        const status = statusOf({ ordersOn: true, posOn: true });
        expect(status.shipping).toBe('UNKNOWN');
        expect(status.payments).toBe('UNKNOWN');
        expect(status.documentSeries).toBe('UNKNOWN');
    });

    it('shipping: done with an active rule, to do without one, not needed without online orders', () => {
        expect(statusOf({ shippingRule: { id: 'r1', status: 'ACTIVE' } }).shipping).toBe('DONE');
        expect(statusOf({ shippingRule: { id: 'r1', status: null } }).shipping).toBe('DONE');
        expect(statusOf({ shippingRule: { id: null, status: null } }).shipping).toBe('TODO');
        expect(statusOf({ shippingRule: { id: 'r1', status: 'ARCHIVED' } }).shipping).toBe('TODO');
        expect(statusOf({ ordersOn: false, posOn: true }).shipping).toBe('NOT_NEEDED');
    });

    it('payments: online needs an active gateway; a counter-only shop needs a payment mode', () => {
        expect(statusOf({ ordersOn: true, paymentSetup: setup('ACTIVE') }).payments).toBe('DONE');
        expect(statusOf({ ordersOn: true, paymentSetup: setup('INACTIVE') }).payments).toBe('TODO');
        expect(statusOf({ ordersOn: true, paymentSetup: setup('NOT_SET') }).payments).toBe('TODO');
        expect(
            statusOf({ ordersOn: false, posOn: true, paymentSetup: setup('NOT_SET') }).payments
        ).toBe('DONE');
        expect(
            statusOf({ ordersOn: false, posOn: true, paymentSetup: setup('NOT_SET', []) }).payments
        ).toBe('TODO');
        expect(statusOf({ ordersOn: false, posOn: false }).payments).toBe('NOT_NEEDED');
    });

    it('document series: done when no case is missing', () => {
        expect(
            statusOf({ seriesReadiness: { missing: 0, cases: [{ status: 'READY' }] } }).documentSeries
        ).toBe('DONE');
        expect(
            statusOf({
                seriesReadiness: { missing: 1, cases: [{ status: 'READY' }, { status: 'MISSING' }] },
            }).documentSeries
        ).toBe('TODO');
        // A count that disagrees with the rows still shows to do.
        expect(
            statusOf({ seriesReadiness: { missing: 0, cases: [{ status: 'MISSING' }] } }).documentSeries
        ).toBe('TODO');
    });

    it('labels are done from the start (defaults print)', () => {
        expect(statusOf({}).labels).toBe('DONE');
    });

    it('a shop with everything set up has nothing left to do', () => {
        const items = buildSetupChecklist({
            ...base,
            shippingRule: { id: 'r1', status: 'ACTIVE' },
            paymentSetup: setup('ACTIVE'),
            seriesReadiness: { missing: 0, cases: [] },
            ordersOn: true,
            posOn: true,
        });
        const progress = setupProgress(items);
        expect(progress.remaining.map((item) => item.id)).not.toContain('shipping');
        expect(progress.remaining.map((item) => item.id)).not.toContain('payments');
        expect(progress.remaining.map((item) => item.id)).not.toContain('documentSeries');
    });
});

/**
 * Shipping settings: the platform-switch banner, the tax class required in REGULAR mode, each
 * save keeping the PUT answer without a refetch, the 409 with Reload, and read-only access.
 */
import type { ReactNode } from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { AxiosError } from 'axios';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { COMMERCE_ROLE, resolveCommerceAccess } from '@/lib/commerce/commerce-access';
import type { CommerceAccessState } from '@/lib/commerce/use-commerce-access';

const state = vi.hoisted(() => ({ access: null as unknown, taxMode: 'UNREGISTERED' as string | null }));
const api = vi.hoisted(() => ({
    fetchCheckoutSettings: vi.fn(),
    updateCheckoutSettings: vi.fn(),
    fetchShippingRule: vi.fn(),
    saveShippingRule: vi.fn(),
}));

vi.mock('@/lib/commerce/use-commerce-access', () => ({ useCommerceAccess: () => state.access }));
vi.mock('@/services/capabilities', () => ({
    readCurrentInstituteIdSafely: () => 'inst-1',
    syncCapabilitiesOnce: () => Promise.resolve(),
}));
vi.mock('@/lib/save-blob', () => ({ saveBlob: vi.fn() }));
vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));
vi.mock('@/components/common/layout-container/route-access-guard', () => ({
    NotInPlanPage: () => <div data-testid="locked-page" />,
}));
vi.mock('react-i18next', async (importOriginal) => ({
    ...(await importOriginal<object>()),
    useTranslation: () => ({ t: (key: string) => key, i18n: { language: 'en' } }),
}));
vi.mock('@tanstack/react-router', () => ({
    Link: ({ children, className }: { children: ReactNode; className?: string }) => (
        <a className={className}>{children}</a>
    ),
    useNavigate: () => vi.fn(),
}));
vi.mock('@/routes/commerce/-shared/commerce-hooks', () => ({
    useTaxSettings: () => ({ data: { tax_mode: state.taxMode } }),
    useTaxClasses: () => ({ data: [] }),
}));
vi.mock('./checkout-settings-api', async (importOriginal) => ({
    ...(await importOriginal<object>()),
    fetchCheckoutSettings: api.fetchCheckoutSettings,
    updateCheckoutSettings: api.updateCheckoutSettings,
}));
vi.mock('./shipping-api', async (importOriginal) => ({
    ...(await importOriginal<object>()),
    fetchShippingRule: api.fetchShippingRule,
    saveShippingRule: api.saveShippingRule,
}));

import { checkoutSettingsKeys, normalizeCheckoutSettings } from './checkout-settings-api';
import { normalizeShippingRule, shippingRuleKeys } from './shipping-api';
import { ShippingSettingsContent, ShippingSettingsPage } from './ShippingSettingsPage';

const settings = (overrides: { platform?: boolean; hold?: number; version?: string } = {}) =>
    normalizeCheckoutSettings({
        buyer_identity: 'EITHER',
        cod: {
            enabled: false,
            max_order_value: 5000,
            staff_confirm_threshold: 3000,
            max_open_orders_per_phone: 2,
            max_refusals: 2,
            confirm_within_hours: 48,
            blocked_pincodes: [],
            platform_enabled: overrides.platform ?? false,
        },
        orders: { refund_shipping_on_rto: true },
        returns: { window_days: 7 },
        dispatch_promise: { hi: null, en: null },
        hold_minutes: overrides.hold ?? 15,
        version: overrides.version ?? 'v-one',
    });

const noRule = normalizeShippingRule({});
const flatRule = (id: string, charge: number) =>
    normalizeShippingRule({ id, basis: 'FLAT', tiers: [{ up_to: null, charge }], cod_charge: 0, status: 'ACTIVE' });

const setAccess = (roles: string[], featureOn = true) => {
    state.access = {
        ...resolveCommerceAccess({ roles, isFeatureOn: () => featureOn }),
        isResolved: true,
    } satisfies CommerceAccessState;
};

const http409 = (ex: string) =>
    new AxiosError('conflict', 'ERR', undefined, undefined, {
        status: 409,
        data: { ex },
        headers: {},
        statusText: '',
        config: {} as never,
    } as never);

let client: QueryClient;
const renderWith = (node: ReactNode) => {
    client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    return render(<QueryClientProvider client={client}>{node}</QueryClientProvider>);
};
const wait = () => new Promise((resolve) => setTimeout(resolve, 20));
const input = (id: string) => document.getElementById(id) as HTMLInputElement;
/** The Save button of the card whose title is given. */
const saveOf = (title: string) =>
    screen.getByText(title).closest('section')!.querySelector('button[type="button"]') as HTMLButtonElement;

describe('ShippingSettingsPage', () => {
    beforeEach(() => {
        for (const fn of Object.values(api)) fn.mockReset();
        state.taxMode = 'UNREGISTERED';
        api.fetchCheckoutSettings.mockResolvedValue(settings());
        api.fetchShippingRule.mockResolvedValue(noRule);
    });

    it('orders module off: the locked page and no request', async () => {
        setAccess(['ADMIN'], false);
        renderWith(<ShippingSettingsPage />);
        expect(screen.getByTestId('locked-page')).toBeTruthy();
        await wait();
        expect(api.fetchCheckoutSettings).not.toHaveBeenCalled();
        expect(api.fetchShippingRule).not.toHaveBeenCalled();
    });

    it('shows the platform-switch banner only while the switch is off', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        const first = renderWith(<ShippingSettingsPage />);
        expect(await screen.findByTestId('cod-platform-off')).toBeTruthy();
        expect(screen.getByText('rule.none')).toBeTruthy();
        expect(screen.getByText('cod.appliesFromNow')).toBeTruthy();
        first.unmount();

        api.fetchCheckoutSettings.mockResolvedValue(settings({ platform: true }));
        renderWith(<ShippingSettingsPage />);
        expect(await screen.findByText('cod.title')).toBeTruthy();
        expect(screen.queryByTestId('cod-platform-off')).toBeNull();
    });

    it('in REGULAR tax mode a charged rule needs a tax class before it is sent', async () => {
        state.taxMode = 'REGULAR';
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        renderWith(<ShippingSettingsPage />);
        await screen.findByText('rule.title');
        fireEvent.change(input('shipping-tier-charge-0'), { target: { value: '80' } });
        fireEvent.click(saveOf('rule.title'));
        expect(await screen.findByText('errors.taxClassRequired')).toBeTruthy();
        expect(api.saveShippingRule).not.toHaveBeenCalled();
    });

    it('a rule save sends replaces_id and keeps the answer without a refetch', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        api.fetchShippingRule.mockResolvedValue(flatRule('rule-1', 50));
        api.saveShippingRule.mockResolvedValue(flatRule('rule-2', 80));
        renderWith(<ShippingSettingsPage />);
        await screen.findByText('rule.title');
        await waitFor(() => expect(input('shipping-tier-charge-0').value).toBe('50'));
        fireEvent.change(input('shipping-tier-charge-0'), { target: { value: '80' } });
        expect(screen.getByTestId('shipping-example').textContent).toBe('rule.example.pays');
        fireEvent.click(saveOf('rule.title'));
        await waitFor(() => expect(api.saveShippingRule).toHaveBeenCalledTimes(1));
        expect(api.saveShippingRule.mock.calls[0]![0]).toEqual({
            basis: 'FLAT',
            tiers: [{ up_to: null, charge: 80 }],
            free_above: null,
            cod_charge: null,
            tax_class_id: null,
            replaces_id: 'rule-1',
        });
        await waitFor(() => expect(client.getQueryData(shippingRuleKeys.all())).toEqual(flatRule('rule-2', 80)));
        expect(api.fetchShippingRule).toHaveBeenCalledTimes(1);
    });

    it('a rule replaced meanwhile shows the server sentence with Reload', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        api.fetchShippingRule.mockResolvedValue(flatRule('rule-1', 50));
        api.saveShippingRule.mockRejectedValue(http409('SHIPPING_RULE_CHANGED: the rule was changed by someone else'));
        renderWith(<ShippingSettingsPage />);
        await waitFor(() => expect(input('shipping-tier-charge-0').value).toBe('50'));
        fireEvent.change(input('shipping-tier-charge-0'), { target: { value: '90' } });
        fireEvent.click(saveOf('rule.title'));
        expect(await screen.findByText('the rule was changed by someone else')).toBeTruthy();
        api.fetchShippingRule.mockResolvedValue(flatRule('rule-3', 70));
        fireEvent.click(screen.getByText('reload'));
        await waitFor(() => expect(input('shipping-tier-charge-0').value).toBe('70'));
    });

    it('a COD save sends cod, orders and version and keeps the answer; the hold card keeps its typing', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        const answer = { ...settings({ version: 'v-two' }) };
        answer.cod = { ...answer.cod, enabled: true };
        api.updateCheckoutSettings.mockResolvedValue(answer);
        renderWith(<ShippingSettingsPage />);
        await screen.findByText('cod.title');
        fireEvent.change(input('checkout-hold-minutes'), { target: { value: '20' } });
        fireEvent.click(document.getElementById('cod-enabled')!);
        fireEvent.click(saveOf('cod.title'));
        await waitFor(() => expect(api.updateCheckoutSettings).toHaveBeenCalledTimes(1));
        const body = api.updateCheckoutSettings.mock.calls[0]![0];
        expect(Object.keys(body).sort()).toEqual(['cod', 'orders', 'version']);
        expect(body.version).toBe('v-one');
        expect(body.cod.enabled).toBe(true);
        await waitFor(() => expect(client.getQueryData(checkoutSettingsKeys.all())).toEqual(answer));
        expect(api.fetchCheckoutSettings).toHaveBeenCalledTimes(1);
        expect(input('checkout-hold-minutes').value).toBe('20');
    });

    it('the hold card sends the promise, the hold and the latest version', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        api.updateCheckoutSettings.mockResolvedValue(settings({ hold: 30, version: 'v-two' }));
        renderWith(<ShippingSettingsPage />);
        await screen.findByText('checkout.title');
        fireEvent.change(input('checkout-hold-minutes'), { target: { value: '61' } });
        fireEvent.click(saveOf('checkout.title'));
        expect(await screen.findByText('errors.whole')).toBeTruthy();
        expect(api.updateCheckoutSettings).not.toHaveBeenCalled();
        fireEvent.change(input('checkout-hold-minutes'), { target: { value: '30' } });
        fireEvent.change(input('checkout-dispatch-en'), { target: { value: 'Ships in 2 days' } });
        fireEvent.click(saveOf('checkout.title'));
        await waitFor(() => expect(api.updateCheckoutSettings).toHaveBeenCalledTimes(1));
        expect(api.updateCheckoutSettings.mock.calls[0]![0]).toEqual({
            dispatch_promise: { hi: '', en: 'Ships in 2 days' },
            hold_minutes: 30,
            version: 'v-one',
        });
    });

    it('a stale version shows the server sentence with Reload', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        api.updateCheckoutSettings.mockRejectedValue(http409('SETTINGS_CHANGED: someone else saved these settings'));
        renderWith(<ShippingSettingsPage />);
        await screen.findByText('cod.title');
        fireEvent.click(document.getElementById('cod-enabled')!);
        fireEvent.click(saveOf('cod.title'));
        expect(await screen.findByText('someone else saved these settings')).toBeTruthy();
    });

    it('accountant: read-only, no Save buttons, fields disabled', async () => {
        setAccess([COMMERCE_ROLE.ACCOUNTANT]);
        renderWith(<ShippingSettingsContent />);
        await screen.findByText('cod.title');
        expect(screen.queryByText('common.save')).toBeNull();
        expect(input('cod-max-order-value').disabled).toBe(true);
        expect(input('checkout-hold-minutes').disabled).toBe(true);
        expect(input('shipping-tier-charge-0').disabled).toBe(true);
    });

    it('warehouse staff: nothing is read', async () => {
        setAccess([COMMERCE_ROLE.WAREHOUSE_STAFF]);
        renderWith(<ShippingSettingsContent />);
        await wait();
        expect(api.fetchCheckoutSettings).not.toHaveBeenCalled();
        expect(api.fetchShippingRule).not.toHaveBeenCalled();
    });
});

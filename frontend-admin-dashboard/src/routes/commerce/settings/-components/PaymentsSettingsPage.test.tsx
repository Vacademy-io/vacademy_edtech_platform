/**
 * Payments settings: the gateway status chip in each state, no credential ever rendered (even
 * when the server sent one by mistake), counter switches read-only for a store manager, and the
 * admin's save sending only the tenders + version and keeping the answer without a refetch.
 */
import type { ReactNode } from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { AxiosError } from 'axios';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { COMMERCE_FEATURE, COMMERCE_ROLE, resolveCommerceAccess } from '@/lib/commerce/commerce-access';
import type { CommerceAccessState } from '@/lib/commerce/use-commerce-access';

const state = vi.hoisted(() => ({ access: null as unknown }));
const api = vi.hoisted(() => ({
    fetchPaymentSetup: vi.fn(),
    saveCounterTenders: vi.fn(),
    fetchPosSettings: vi.fn(),
}));

vi.mock('@/lib/commerce/use-commerce-access', () => ({ useCommerceAccess: () => state.access }));
vi.mock('@/services/capabilities', () => ({
    readCurrentInstituteIdSafely: () => 'inst-1',
    syncCapabilitiesOnce: () => Promise.resolve(),
}));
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
vi.mock('./payments-api', async (importOriginal) => ({
    ...(await importOriginal<object>()),
    fetchPaymentSetup: api.fetchPaymentSetup,
    saveCounterTenders: api.saveCounterTenders,
}));
vi.mock('@/routes/commerce/pos/-shared/pos-api', async (importOriginal) => ({
    ...(await importOriginal<object>()),
    fetchPosSettings: api.fetchPosSettings,
}));

import { normalizeSettings } from '@/routes/commerce/pos/-shared/pos-api';
import { posKeys } from '@/routes/commerce/pos/-shared/pos-hooks';
import { normalizePaymentSetup, paymentSetupKeys } from './payments-api';
import { PaymentsSettingsPage } from './PaymentsSettingsPage';

const SECRET = 'KEYSECRET-unique-4f1d9c';
const FULL_KEY = 'rzp_live_PUBLICID00Q7x2';

const setup = (status: string, extra: Record<string, unknown> = {}) =>
    normalizePaymentSetup({
        online: { vendor: 'RAZORPAY', status, key_hint: status === 'ACTIVE' ? '…Q7x2' : null, mode: 'LIVE', ...extra },
        cod: { enabled: true, platform_enabled: false, max_order_value: 5000, staff_confirm_threshold: 3000 },
        pos: { tenders_all: ['CASH', 'UPI', 'CARD', 'BANK_TRANSFER', 'CHEQUE'], tenders_on: ['CASH', 'UPI', 'CARD'] },
        accounts_on: false,
    });

const posSettings = (tenders: string[] | null, version: string) =>
    normalizeSettings({ cashier_discount_percent: 5, tenders, tenders_configured: tenders !== null, version });

const setAccess = (roles: string[], features: string[] = [COMMERCE_FEATURE.ORDERS, COMMERCE_FEATURE.POS]) => {
    state.access = {
        ...resolveCommerceAccess({ roles, isFeatureOn: (key) => features.includes(key) }),
        isResolved: true,
    } satisfies CommerceAccessState;
};

const conflict = new AxiosError('conflict', 'ERR', undefined, undefined, {
    status: 409,
    data: { ex: 'SETTINGS_CHANGED: someone else saved these settings' },
    headers: {},
    statusText: '',
    config: {} as never,
} as never);

let client: QueryClient;
const renderPage = () => {
    client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    return render(
        <QueryClientProvider client={client}>
            <PaymentsSettingsPage />
        </QueryClientProvider>
    );
};
const wait = () => new Promise((resolve) => setTimeout(resolve, 20));
const tenderSwitch = (mode: string) => document.getElementById(`payments-tender-${mode}`) as HTMLButtonElement;

describe('PaymentsSettingsPage', () => {
    beforeEach(() => {
        api.fetchPaymentSetup.mockReset();
        api.saveCounterTenders.mockReset();
        api.fetchPosSettings.mockReset();
        api.fetchPaymentSetup.mockResolvedValue(setup('NOT_SET'));
        api.fetchPosSettings.mockResolvedValue(posSettings(['CASH', 'UPI', 'CARD'], 'v-1'));
    });

    it('modules off: the locked page and no request', async () => {
        setAccess(['ADMIN'], []);
        renderPage();
        expect(screen.getByTestId('locked-page')).toBeTruthy();
        await wait();
        expect(api.fetchPaymentSetup).not.toHaveBeenCalled();
    });

    it('no gateway: "not set up" and the prepaid warning', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        renderPage();
        expect(await screen.findByText('online.status.NOT_SET')).toBeTruthy();
        expect(screen.getByText('online.prepaidWillFail')).toBeTruthy();
        expect(screen.queryByTestId('payments-key-hint')).toBeNull();
        expect(screen.getByText('online.askAdmin')).toBeTruthy();
        expect(screen.queryByText('online.openGateways')).toBeNull();
    });

    it('switched-off gateway: "switched off" and the prepaid warning', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        api.fetchPaymentSetup.mockResolvedValue(setup('INACTIVE'));
        renderPage();
        expect(await screen.findByText('online.status.INACTIVE')).toBeTruthy();
        expect(screen.getByText('online.prepaidWillFail')).toBeTruthy();
    });

    it('active gateway: chip, live keys and the hint; the admin gets the link', async () => {
        setAccess(['ADMIN']);
        api.fetchPaymentSetup.mockResolvedValue(setup('ACTIVE'));
        renderPage();
        expect(await screen.findByText('online.status.ACTIVE')).toBeTruthy();
        expect(screen.getByText('online.mode.LIVE')).toBeTruthy();
        expect(screen.getByTestId('payments-key-hint')).toBeTruthy();
        expect(screen.queryByText('online.prepaidWillFail')).toBeNull();
        expect(screen.getByText('online.openGateways')).toBeTruthy();
        expect(screen.getByText('cod.platformOff')).toBeTruthy();
    });

    it('no secret field is rendered, even one the server should never send', async () => {
        setAccess(['ADMIN']);
        api.fetchPaymentSetup.mockResolvedValue(
            setup('ACTIVE', { key_hint: FULL_KEY, key_secret: SECRET, webhook_secret: SECRET })
        );
        const view = renderPage();
        await screen.findByText('online.status.ACTIVE');
        const text = view.container.textContent ?? '';
        expect(text).not.toContain(SECRET);
        expect(text).not.toContain(FULL_KEY);
        expect(screen.queryByTestId('payments-key-hint')).toBeNull();
        expect(view.container.querySelectorAll('input[type="password"], input[type="text"], textarea')).toHaveLength(0);
    });

    it('store manager: counter switches are read only, no Save, no counter-settings request', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        renderPage();
        await screen.findByText('tenders.title');
        for (const mode of ['CASH', 'UPI', 'CARD', 'BANK_TRANSFER', 'CHEQUE']) {
            expect(tenderSwitch(mode).disabled).toBe(true);
        }
        expect(tenderSwitch('CARD').getAttribute('data-state')).toBe('checked');
        expect(tenderSwitch('CHEQUE').getAttribute('data-state')).toBe('unchecked');
        expect(screen.getByText('tenders.readOnly')).toBeTruthy();
        expect(screen.queryByText('common.save')).toBeNull();
        expect(api.fetchPosSettings).not.toHaveBeenCalled();
    });

    it('admin: cash cannot be switched off; Save sends only the tenders and the version, no refetch', async () => {
        setAccess(['ADMIN']);
        api.saveCounterTenders.mockResolvedValue(posSettings(['CASH', 'UPI'], 'v-2'));
        renderPage();
        await screen.findByText('tenders.title');
        await waitFor(() => expect(tenderSwitch('UPI').disabled).toBe(false));
        expect(tenderSwitch('CASH').disabled).toBe(true);
        fireEvent.click(tenderSwitch('CARD'));
        fireEvent.click(screen.getByText('common.save'));
        await waitFor(() => expect(api.saveCounterTenders).toHaveBeenCalledTimes(1));
        expect(api.saveCounterTenders).toHaveBeenCalledWith(['CASH', 'UPI'], 'v-1');
        await waitFor(() => expect(client.getQueryData(posKeys.settings())).toMatchObject({ version: 'v-2' }));
        expect(client.getQueryData(paymentSetupKeys.all())).toMatchObject({ pos: { tenders_on: ['CASH', 'UPI'] } });
        expect(api.fetchPosSettings).toHaveBeenCalledTimes(1);
    });

    it('admin: a 409 shows the server sentence with Reload', async () => {
        setAccess(['ADMIN']);
        api.saveCounterTenders.mockRejectedValue(conflict);
        renderPage();
        await screen.findByText('tenders.title');
        await waitFor(() => expect(tenderSwitch('UPI').disabled).toBe(false));
        fireEvent.click(tenderSwitch('UPI'));
        fireEvent.click(screen.getByText('common.save'));
        expect(await screen.findByText('tenders.reload')).toBeTruthy();
        api.fetchPosSettings.mockResolvedValue(posSettings(['CASH'], 'v-3'));
        fireEvent.click(screen.getByText('tenders.reload'));
        await waitFor(() => expect(tenderSwitch('UPI').getAttribute('data-state')).toBe('unchecked'));
    });

    it('counter module off: no tender card; orders off: no online or COD card', async () => {
        setAccess(['ADMIN'], [COMMERCE_FEATURE.ORDERS]);
        const view = renderPage();
        await screen.findByText('online.title');
        expect(screen.queryByText('tenders.title')).toBeNull();
        view.unmount();

        setAccess(['ADMIN'], [COMMERCE_FEATURE.POS]);
        renderPage();
        await screen.findByText('tenders.title');
        expect(screen.queryByText('online.title')).toBeNull();
        expect(screen.queryByText('cod.title')).toBeNull();
    });
});

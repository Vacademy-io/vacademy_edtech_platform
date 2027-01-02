/**
 * Returns settings: the defaults render, Save sends only `returns` + `version`, a 409 shows the
 * server's sentence with Reload, and a read-only person gets no Save and disabled fields.
 */
import type { ReactNode } from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { AxiosError } from 'axios';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { COMMERCE_ROLE, resolveCommerceAccess } from '@/lib/commerce/commerce-access';
import type { CommerceAccessState } from '@/lib/commerce/use-commerce-access';

const state = vi.hoisted(() => ({ access: null as unknown }));
const api = vi.hoisted(() => ({ fetchCheckoutSettings: vi.fn(), updateCheckoutSettings: vi.fn() }));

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
vi.mock('./checkout-settings-api', async (importOriginal) => ({
    ...(await importOriginal<object>()),
    fetchCheckoutSettings: api.fetchCheckoutSettings,
    updateCheckoutSettings: api.updateCheckoutSettings,
}));

import { checkoutSettingsKeys, normalizeCheckoutSettings } from './checkout-settings-api';
import { ReturnsSettingsContent, ReturnsSettingsPage } from './ReturnsSettingsPage';

const answer = (windowDays: number, version: string) =>
    normalizeCheckoutSettings({
        buyer_identity: 'EITHER',
        cod: { enabled: false, max_order_value: 5000 },
        orders: { refund_shipping_on_rto: true },
        returns: {
            window_days: windowDays,
            allowed_reasons: ['DEFECTIVE', 'WRONG_ITEM', 'DAMAGED_IN_TRANSIT'],
            photo_required: false,
            return_shipping_paid_by: 'SELLER',
            policy_text: { hi: '', en: '' },
        },
        version,
    });

const setAccess = (roles: string[], featureOn = true) => {
    state.access = {
        ...resolveCommerceAccess({ roles, isFeatureOn: () => featureOn }),
        isResolved: true,
    } satisfies CommerceAccessState;
};

const conflict = new AxiosError('conflict', 'ERR', undefined, undefined, {
    status: 409,
    data: { ex: 'SETTINGS_CHANGED: these settings were changed by someone else' },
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
const windowInput = () => document.getElementById('returns-window-days') as HTMLInputElement;

describe('ReturnsSettingsPage', () => {
    beforeEach(() => {
        api.fetchCheckoutSettings.mockReset();
        api.updateCheckoutSettings.mockReset();
        api.fetchCheckoutSettings.mockResolvedValue(answer(7, 'v-one'));
    });

    it('module off: the locked page and no request', async () => {
        setAccess(['ADMIN'], false);
        renderWith(<ReturnsSettingsPage />);
        expect(screen.getByTestId('locked-page')).toBeTruthy();
        await wait();
        expect(api.fetchCheckoutSettings).not.toHaveBeenCalled();
    });

    it('manager: renders the defaults', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        renderWith(<ReturnsSettingsPage />);
        expect(await screen.findByText('title')).toBeTruthy();
        expect(windowInput().value).toBe('7');
        for (const reason of ['DEFECTIVE', 'WRONG_ITEM', 'DAMAGED_IN_TRANSIT']) {
            expect(document.getElementById(`returns-reason-${reason}`)?.getAttribute('data-state')).toBe('checked');
        }
        for (const reason of ['SIZE', 'CHANGED_MIND', 'OTHER']) {
            expect(document.getElementById(`returns-reason-${reason}`)?.getAttribute('data-state')).toBe('unchecked');
        }
        expect(screen.getByText('notes.collectionWins')).toBeTruthy();
        expect(screen.getByText('notes.policyTextUse')).toBeTruthy();
        expect(screen.getByText('appliesFromNow')).toBeTruthy();
        expect((screen.getByText('common.save').closest('button') as HTMLButtonElement).disabled).toBe(true);
    });

    it('Save sends only returns and version, and keeps the answer without a refetch', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        api.updateCheckoutSettings.mockResolvedValue(answer(10, 'v-two'));
        renderWith(<ReturnsSettingsPage />);
        await screen.findByText('title');
        fireEvent.change(windowInput(), { target: { value: '10' } });
        fireEvent.click(screen.getByText('common.save'));
        await waitFor(() => expect(api.updateCheckoutSettings).toHaveBeenCalledTimes(1));
        const body = api.updateCheckoutSettings.mock.calls[0]![0];
        expect(Object.keys(body).sort()).toEqual(['returns', 'version']);
        expect(body.version).toBe('v-one');
        expect(body.returns.window_days).toBe(10);
        await waitFor(() => expect(client.getQueryData(checkoutSettingsKeys.all())).toEqual(answer(10, 'v-two')));
        expect(api.fetchCheckoutSettings).toHaveBeenCalledTimes(1);
    });

    it('a 409 shows the server sentence with Reload, which loads the new values', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        api.updateCheckoutSettings.mockRejectedValue(conflict);
        renderWith(<ReturnsSettingsPage />);
        await screen.findByText('title');
        fireEvent.change(windowInput(), { target: { value: '12' } });
        fireEvent.click(screen.getByText('common.save'));
        expect(await screen.findByText('these settings were changed by someone else')).toBeTruthy();
        api.fetchCheckoutSettings.mockResolvedValue(answer(14, 'v-three'));
        fireEvent.click(screen.getByText('reload'));
        await waitFor(() => expect(windowInput().value).toBe('14'));
        expect(screen.queryByText('these settings were changed by someone else')).toBeNull();
    });

    it('blocks Save when reasons are empty while returns are on', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        renderWith(<ReturnsSettingsPage />);
        await screen.findByText('title');
        for (const reason of ['DEFECTIVE', 'WRONG_ITEM', 'DAMAGED_IN_TRANSIT']) {
            fireEvent.click(document.getElementById(`returns-reason-${reason}`)!);
        }
        fireEvent.click(screen.getByText('common.save'));
        expect(await screen.findByText('errors.reasons')).toBeTruthy();
        expect(api.updateCheckoutSettings).not.toHaveBeenCalled();
    });

    it('accountant: read-only, no Save and disabled fields', async () => {
        setAccess([COMMERCE_ROLE.ACCOUNTANT]);
        renderWith(<ReturnsSettingsContent />);
        expect(await screen.findByText('readOnly')).toBeTruthy();
        expect(screen.queryByText('common.save')).toBeNull();
        expect(windowInput().disabled).toBe(true);
        expect((document.getElementById('returns-reason-DEFECTIVE') as HTMLButtonElement).disabled).toBe(true);
    });

    it('accountant on the page itself: the settings gate says no access', async () => {
        setAccess([COMMERCE_ROLE.ACCOUNTANT]);
        renderWith(<ReturnsSettingsPage />);
        expect(screen.getByText('noAccess.title')).toBeTruthy();
        await wait();
        expect(api.fetchCheckoutSettings).not.toHaveBeenCalled();
    });

    it('warehouse staff: nothing is read', async () => {
        setAccess([COMMERCE_ROLE.WAREHOUSE_STAFF]);
        renderWith(<ReturnsSettingsContent />);
        await wait();
        expect(api.fetchCheckoutSettings).not.toHaveBeenCalled();
    });
});

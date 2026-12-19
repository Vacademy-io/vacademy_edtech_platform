/**
 * Labels and receipts settings: today's defaults render with the preview, Save sends both
 * sections + version and keeps the PUT answer (no refetch), a 409 shows the server's sentence
 * with Reload, a footer over 200 blocks Save, and a person who cannot write gets no Save.
 */
import type { ReactNode } from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { AxiosError } from 'axios';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { COMMERCE_ROLE, resolveCommerceAccess } from '@/lib/commerce/commerce-access';
import type { CommerceAccessState } from '@/lib/commerce/use-commerce-access';

const state = vi.hoisted(() => ({ access: null as unknown }));
const api = vi.hoisted(() => ({ fetchPrintSettings: vi.fn(), updatePrintSettings: vi.fn() }));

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
vi.mock('./print-settings-api', async (importOriginal) => ({
    ...(await importOriginal<object>()),
    fetchPrintSettings: api.fetchPrintSettings,
    updatePrintSettings: api.updatePrintSettings,
}));

import { normalizePrintSettings, printSettingsKeys } from './print-settings-api';
import { LabelsSettingsContent, LabelsSettingsPage } from './LabelsSettingsPage';

const answer = (version: string, over: Record<string, unknown> = {}) =>
    normalizePrintSettings({
        labels: { default_template: 'STICKER_50X25', default_language: 'both', show_qr: true, show_sku: true, show_variant: true, show_price: true },
        receipt: { width_mm: 80, footer: { hi: null, en: null }, show_logo: false },
        configured: false,
        version,
        ...over,
    });

const setAccess = (roles: string[], featureOn = true) => {
    state.access = {
        ...resolveCommerceAccess({ roles, isFeatureOn: () => featureOn }),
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
const renderWith = (node: ReactNode) => {
    client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    return render(<QueryClientProvider client={client}>{node}</QueryClientProvider>);
};
const wait = () => new Promise((resolve) => setTimeout(resolve, 20));
const saveButton = () => screen.getByText('common.save').closest('button') as HTMLButtonElement;
const footerEn = () => document.getElementById('receipt-footer-en') as HTMLTextAreaElement;

describe('LabelsSettingsPage', () => {
    beforeEach(() => {
        api.fetchPrintSettings.mockReset();
        api.updatePrintSettings.mockReset();
        api.fetchPrintSettings.mockResolvedValue(answer('v-one'));
    });

    it('modules off: the locked page and no request', async () => {
        setAccess(['ADMIN'], false);
        renderWith(<LabelsSettingsPage />);
        expect(screen.getByTestId('locked-page')).toBeTruthy();
        await wait();
        expect(api.fetchPrintSettings).not.toHaveBeenCalled();
    });

    it("manager: today's defaults, the always-printed lines and both previews", async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        renderWith(<LabelsSettingsPage />);
        expect(await screen.findByText('labels.title')).toBeTruthy();
        expect(document.getElementById('labels-template-STICKER_50X25')?.getAttribute('data-state')).toBe('checked');
        expect(document.getElementById('labels-language-both')?.getAttribute('data-state')).toBe('checked');
        for (const key of ['show_qr', 'show_sku', 'show_variant', 'show_price']) {
            expect(document.getElementById(`labels-${key}`)?.getAttribute('data-state')).toBe('checked');
        }
        expect(document.getElementById('receipt-show-logo')?.getAttribute('data-state')).toBe('unchecked');
        expect(screen.getByText('labels.always.mrp')).toBeTruthy();
        expect(screen.getByText('receipt.always')).toBeTruthy();
        expect(screen.getByTestId('labels-preview').querySelectorAll('[data-testid="print-label"]')).toHaveLength(2);
        expect(screen.getByTestId('pos-receipt-preview')).toBeTruthy();
        expect(saveButton().disabled).toBe(true);
    });

    it('switching the SKU off shows in the preview at once', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        renderWith(<LabelsSettingsPage />);
        await screen.findByText('labels.title');
        expect(screen.getAllByTestId('label-code-line')[0]!.textContent).toBe('PTEST00001 · TST-0001');
        fireEvent.click(document.getElementById('labels-show_sku')!);
        expect(screen.getAllByTestId('label-code-line')[0]!.textContent).toBe('PTEST00001');
    });

    it('Save sends both sections and the version, and keeps the answer without a refetch', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        const saved = answer('v-two', { configured: true, receipt: { width_mm: 80, footer: { en: 'Visit again' }, show_logo: false } });
        api.updatePrintSettings.mockResolvedValue(saved);
        renderWith(<LabelsSettingsPage />);
        await screen.findByText('labels.title');
        fireEvent.change(footerEn(), { target: { value: '  Visit again ' } });
        expect(screen.getByTestId('receipt-footer').textContent).toBe('Visit again');
        fireEvent.click(screen.getByText('common.save'));
        await waitFor(() => expect(api.updatePrintSettings).toHaveBeenCalledTimes(1));
        const body = api.updatePrintSettings.mock.calls[0]![0];
        expect(Object.keys(body).sort()).toEqual(['labels', 'receipt', 'version']);
        expect(body.version).toBe('v-one');
        expect(body.receipt.footer).toEqual({ hi: '', en: 'Visit again' });
        await waitFor(() => expect(client.getQueryData(printSettingsKeys.all())).toEqual(saved));
        expect(api.fetchPrintSettings).toHaveBeenCalledTimes(1);
    });

    it('a 409 shows the server sentence with Reload, which loads the new values', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        api.updatePrintSettings.mockRejectedValue(conflict);
        renderWith(<LabelsSettingsPage />);
        await screen.findByText('labels.title');
        fireEvent.change(footerEn(), { target: { value: 'Mine' } });
        fireEvent.click(screen.getByText('common.save'));
        expect(await screen.findByText('someone else saved these settings')).toBeTruthy();
        api.fetchPrintSettings.mockResolvedValue(answer('v-three', { receipt: { footer: { en: 'Theirs' } } }));
        fireEvent.click(screen.getByText('reload'));
        await waitFor(() => expect(footerEn().value).toBe('Theirs'));
        expect(screen.queryByText('someone else saved these settings')).toBeNull();
    });

    it('a footer over 200 characters blocks Save', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        renderWith(<LabelsSettingsPage />);
        await screen.findByText('labels.title');
        fireEvent.change(footerEn(), { target: { value: 'a'.repeat(201) } });
        fireEvent.click(screen.getByText('common.save'));
        expect(await screen.findByText('errors.footerTooLong')).toBeTruthy();
        expect(api.updatePrintSettings).not.toHaveBeenCalled();
    });

    it('a person who cannot write sees the values read-only', async () => {
        setAccess([COMMERCE_ROLE.ACCOUNTANT]);
        renderWith(<LabelsSettingsContent />);
        expect(await screen.findByText('readOnly')).toBeTruthy();
        expect(screen.queryByText('common.save')).toBeNull();
        expect(footerEn().disabled).toBe(true);
        expect((document.getElementById('labels-show_qr') as HTMLButtonElement).disabled).toBe(true);
    });

    it('cashier on the page itself: the settings gate says no access and nothing is read', async () => {
        setAccess([COMMERCE_ROLE.POS_CASHIER]);
        renderWith(<LabelsSettingsPage />);
        expect(screen.getByText('noAccess.title')).toBeTruthy();
        await wait();
        expect(api.fetchPrintSettings).not.toHaveBeenCalled();
    });
});

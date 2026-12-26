/**
 * Settings → Documents and numbering: the readiness rows, no edit action on a
 * series, the invoice timing write carries only `invoice_at`, and no request
 * at all when neither the orders nor the counter module is on.
 */
import type { ReactNode } from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { COMMERCE_FEATURE, COMMERCE_ROLE, resolveCommerceAccess } from '@/lib/commerce/commerce-access';
import type { CommerceAccessState } from '@/lib/commerce/use-commerce-access';

const state = vi.hoisted(() => ({ access: null as unknown }));
const http = vi.hoisted(() => ({ get: vi.fn(), put: vi.fn(), post: vi.fn() }));

vi.mock('@/lib/auth/axiosInstance', () => ({ default: http }));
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
    Link: ({ children }: { children: ReactNode }) => <a>{children}</a>,
    useNavigate: () => vi.fn(),
}));
vi.mock('@/routes/commerce/-shared/commerce-hooks', async (importOriginal) => ({
    ...(await importOriginal<object>()),
    useLocations: () => ({ data: [] }),
}));
vi.mock('@/routes/commerce/pos/-shared/pos-hooks', () => ({ useRegisters: () => ({ data: [] }) }));
vi.mock('@/routes/commerce/-components/CatalogueBits', async (importOriginal) => ({
    ...(await importOriginal<object>()),
    PlainSelect: ({
        label,
        value,
        onChange,
        options,
        disabled,
    }: {
        label: string;
        value: string;
        onChange: (v: string) => void;
        options: { value: string; label: string }[];
        disabled?: boolean;
    }) => (
        <select aria-label={label} value={value} disabled={disabled} onChange={(e) => onChange(e.target.value)}>
            <option value="" />
            {options.map((o) => (
                <option key={o.value} value={o.value}>
                    {o.label}
                </option>
            ))}
        </select>
    ),
}));

import { DocumentsSettingsPage } from './DocumentsSettingsPage';

const READINESS = {
    financial_year: '2026-27',
    tax_mode: 'UNREGISTERED',
    tax_configured: true,
    sale_document_type: 'INVOICE',
    orders_on: true,
    pos_on: false,
    online_locations: 1,
    active_registers: 0,
    missing: 1,
    bill_books: [],
    cases: [
        {
            document_type: 'INVOICE',
            channel: 'ONLINE',
            location_id: 'loc-1',
            location_name: 'Test Store',
            register_id: null,
            register_name: null,
            seller_gstin: null,
            status: 'READY',
            series_id: 's-1',
            prefix: 'TS',
            next_number: 'TS2627-00001',
            carried_over: false,
        },
        {
            document_type: 'CREDIT_NOTE',
            channel: 'ONLINE',
            location_id: 'loc-1',
            location_name: 'Test Store',
            register_id: null,
            register_name: null,
            seller_gstin: null,
            status: 'MISSING',
            series_id: null,
            prefix: null,
            next_number: null,
            carried_over: false,
        },
    ],
};

const SERIES = {
    content: [
        {
            id: 's-1',
            kind: 'SYSTEM',
            document_type: 'INVOICE',
            channel: 'ALL',
            prefix: 'TS',
            financial_year: '2026-27',
            status: 'ACTIVE',
            next_number: 'TS2627-00001',
        },
        {
            id: 's-2',
            kind: 'SYSTEM',
            document_type: 'INVOICE',
            channel: 'ALL',
            prefix: 'TR',
            financial_year: '2026-27',
            status: 'CLOSED',
            next_number: 'TR2627-00041',
        },
    ],
};

const setAccess = (features: string[]) => {
    state.access = {
        ...resolveCommerceAccess({ roles: [COMMERCE_ROLE.STORE_MANAGER], isFeatureOn: (key) => features.includes(key) }),
        isResolved: true,
    } satisfies CommerceAccessState;
};

const renderPage = () =>
    render(
        <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
            <DocumentsSettingsPage />
        </QueryClientProvider>
    );

describe('DocumentsSettingsPage', () => {
    beforeEach(() => {
        http.get.mockReset();
        http.put.mockReset();
        http.post.mockReset();
        http.get.mockImplementation(async (url: string) => {
            if (url.endsWith('/document-series/readiness')) return { data: READINESS };
            if (url.endsWith('/document-series')) return { data: SERIES };
            if (url.endsWith('/settings')) return { data: { configured: true, tax_mode: 'UNREGISTERED', invoice_at: 'PACKED' } };
            return { data: null };
        });
    });

    it('lists each kind of sale with its series, and Add on a missing one', async () => {
        setAccess([COMMERCE_FEATURE.ORDERS]);
        renderPage();
        expect(await screen.findByText('readiness.rowMissing')).toBeTruthy();
        expect(screen.getByText('readiness.rowReady')).toBeTruthy();
        expect(screen.getAllByRole('button', { name: /readiness\.add/ })).toHaveLength(1);
    });

    it('offers close and reopen but never an edit', async () => {
        setAccess([COMMERCE_FEATURE.ORDERS]);
        renderPage();
        expect(await screen.findByRole('button', { name: 'series.close' })).toBeTruthy();
        expect(screen.getByRole('button', { name: 'series.reopen' })).toBeTruthy();
        expect(screen.queryByRole('button', { name: /edit/i })).toBeNull();
        expect(screen.queryByLabelText(/edit/i)).toBeNull();
    });

    it('saves the invoice timing with only invoice_at', async () => {
        setAccess([COMMERCE_FEATURE.ORDERS]);
        http.put.mockResolvedValue({ data: { configured: true, tax_mode: 'UNREGISTERED', invoice_at: 'CONFIRMED' } });
        renderPage();
        const select = (await screen.findByLabelText('timing.label')) as HTMLSelectElement;
        await waitFor(() => expect(select.value).toBe('PACKED'));
        fireEvent.change(select, { target: { value: 'CONFIRMED' } });
        const buttons = screen.getAllByRole('button', { name: 'common.save' });
        fireEvent.click(buttons[buttons.length - 1]!);
        await waitFor(() => expect(http.put).toHaveBeenCalledTimes(1));
        const [url, body] = http.put.mock.calls[0]!;
        expect(String(url).endsWith('/settings')).toBe(true);
        expect(body).toEqual({ invoice_at: 'CONFIRMED' });
    });

    it('a counter-only shop has no invoice timing field', async () => {
        setAccess([COMMERCE_FEATURE.POS]);
        renderPage();
        await screen.findByText('readiness.rowMissing');
        expect(screen.queryByLabelText('timing.label')).toBeNull();
        expect(http.get.mock.calls.some(([url]) => String(url).endsWith('/settings'))).toBe(false);
    });

    it('makes no request when neither module is on', () => {
        setAccess([COMMERCE_FEATURE.CATALOGUE]);
        renderPage();
        expect(screen.getByTestId('locked-page')).toBeTruthy();
        expect(http.get).not.toHaveBeenCalled();
    });
});

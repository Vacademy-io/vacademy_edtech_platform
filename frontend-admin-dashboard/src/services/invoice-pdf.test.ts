import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const h = vi.hoisted(() => ({
    token: 'token-1' as string | null,
    refreshToken: 'refresh-1' as string | null,
    expired: false,
    instituteId: 'inst-1' as string | undefined,
    refreshTokens: vi.fn(),
    toastError: vi.fn(),
}));

vi.mock('@/constants/urls', () => ({ BASE_URL: 'https://api.example.com' }));
vi.mock('@/constants/auth/tokens', () => ({
    TokenKey: { accessToken: 'accessToken', refreshToken: 'refreshToken' },
}));
// The real sign-in headers and the real clientId rule run; only what they read is replaced.
vi.mock('@/lib/auth/sessionUtility', () => ({
    getTokenFromCookie: (key: string) => (key === 'refreshToken' ? h.refreshToken : h.token),
    isTokenExpired: () => h.expired,
    refreshTokens: h.refreshTokens,
}));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => h.instituteId }));
vi.mock('@/services/invoice-service', () => ({
    getInvoiceDownloadUrl: (id: string) =>
        `https://api.example.com/admin-core-service/v1/invoices/${id}/download`,
}));
vi.mock('sonner', () => ({ toast: { error: h.toastError } }));

import { downloadInvoicePdf, fetchInvoicePdfObjectUrl, storedInvoicePdfUrl } from './invoice-pdf';

const API_PDF = 'https://api.example.com/admin-core-service/v1/invoices/inv-1/download';
const STORED_PDF = 'https://files.example.com/inv-1.pdf';

describe('an invoice PDF', () => {
    const fetchMock = vi.fn();
    const openMock = vi.fn();
    const createObjectURL = URL.createObjectURL;
    const revokeObjectURL = URL.revokeObjectURL;

    beforeEach(() => {
        h.token = 'token-1';
        h.refreshToken = 'refresh-1';
        h.expired = false;
        h.instituteId = 'inst-1';
        h.refreshTokens.mockReset();
        h.toastError.mockReset();
        fetchMock.mockReset();
        fetchMock.mockResolvedValue({
            ok: true,
            blob: async () => new Blob(['%PDF-1.7'], { type: 'application/pdf' }),
        });
        openMock.mockReset();
        vi.stubGlobal('fetch', fetchMock);
        vi.stubGlobal('open', openMock);
        URL.createObjectURL = () => 'blob:pdf';
        URL.revokeObjectURL = () => undefined;
    });

    afterEach(() => {
        vi.unstubAllGlobals();
        URL.createObjectURL = createObjectURL;
        URL.revokeObjectURL = revokeObjectURL;
    });

    const sentHeaders = () => fetchMock.mock.calls[0]?.[1]?.headers;

    describe('fetched for the preview', () => {
        it('signs the request to our own API and names the institute', async () => {
            await fetchInvoicePdfObjectUrl({ id: 'inv-1' });
            expect(fetchMock).toHaveBeenCalledWith(API_PDF, {
                credentials: 'omit',
                headers: { Authorization: 'Bearer token-1', clientId: 'inst-1' },
            });
            expect(h.refreshTokens).not.toHaveBeenCalled();
        });

        it('sends a stored file address clean', async () => {
            await fetchInvoicePdfObjectUrl({ id: 'inv-1', pdf_url: STORED_PDF });
            expect(fetchMock).toHaveBeenCalledWith(STORED_PDF, {
                credentials: 'omit',
                headers: {},
            });
        });

        it('does not sign an address that only begins like our API', async () => {
            await fetchInvoicePdfObjectUrl({
                id: 'inv-1',
                pdf_url: 'https://api.example.com.files.example.org/inv-1.pdf',
            });
            expect(sentHeaders()).toEqual({});
        });

        it('leaves out what it does not have', async () => {
            h.token = null;
            h.instituteId = undefined;
            await fetchInvoicePdfObjectUrl({ id: 'inv-1' });
            expect(fetchMock.mock.calls[0]?.[1]).toEqual({ credentials: 'omit', headers: {} });
        });

        it('sends no clientId when no institute is chosen', async () => {
            h.instituteId = undefined;
            await fetchInvoicePdfObjectUrl({ id: 'inv-1' });
            expect(sentHeaders()).toEqual({ Authorization: 'Bearer token-1' });
        });

        it('renews an expired sign-in before the request', async () => {
            h.expired = true;
            h.refreshTokens.mockImplementation(async () => {
                h.token = 'token-2';
            });
            await fetchInvoicePdfObjectUrl({ id: 'inv-1' });
            expect(h.refreshTokens).toHaveBeenCalledWith('refresh-1');
            expect(sentHeaders()).toEqual({ Authorization: 'Bearer token-2', clientId: 'inst-1' });
        });

        it('sends the request as it is when the sign-in cannot be renewed', async () => {
            h.expired = true;
            h.refreshTokens.mockRejectedValue(new Error('offline'));
            await fetchInvoicePdfObjectUrl({ id: 'inv-1' });
            expect(sentHeaders()).toEqual({ Authorization: 'Bearer token-1', clientId: 'inst-1' });
        });

        it('fails when the server refuses', async () => {
            fetchMock.mockResolvedValue({ ok: false, status: 403 });
            await expect(fetchInvoicePdfObjectUrl({ id: 'inv-1' })).rejects.toThrow('403');
        });
    });

    describe('downloaded', () => {
        it('opens nothing when our own API refuses: a new tab could not sign in', async () => {
            fetchMock.mockResolvedValue({ ok: false, status: 403 });
            await downloadInvoicePdf({ id: 'inv-1' });
            expect(openMock).not.toHaveBeenCalled();
            expect(h.toastError).toHaveBeenCalledTimes(1);
        });

        it('opens a stored address in a new tab when it cannot be fetched', async () => {
            fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));
            await downloadInvoicePdf({ id: 'inv-1', pdfUrl: STORED_PDF });
            expect(openMock).toHaveBeenCalledWith(STORED_PDF, '_blank', 'noopener,noreferrer');
            expect(h.toastError).not.toHaveBeenCalled();
        });

        it('saves the file under the invoice number', async () => {
            const clicked: { href: string; download: string }[] = [];
            const click = vi
                .spyOn(HTMLAnchorElement.prototype, 'click')
                .mockImplementation(function (this: HTMLAnchorElement) {
                    clicked.push({ href: this.href, download: this.download });
                });
            await downloadInvoicePdf({ id: 'inv-1', invoice_number: 'INV/2026/0001' });
            click.mockRestore();
            expect(clicked).toEqual([{ href: 'blob:pdf', download: 'Invoice-INV-2026-0001.pdf' }]);
            expect(openMock).not.toHaveBeenCalled();
            expect(h.toastError).not.toHaveBeenCalled();
        });
    });

    it('knows a stored address from none', () => {
        expect(storedInvoicePdfUrl({ id: 'inv-1' })).toBeNull();
        expect(storedInvoicePdfUrl({ id: 'inv-1', pdf_url: null, pdfUrl: STORED_PDF })).toBe(
            STORED_PDF
        );
    });
});

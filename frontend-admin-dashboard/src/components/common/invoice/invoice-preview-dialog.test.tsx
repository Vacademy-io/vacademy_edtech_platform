import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';

vi.mock('@/constants/urls', () => ({ BASE_URL: 'https://api.example.com' }));
vi.mock('@/constants/auth/tokens', () => ({
    TokenKey: { accessToken: 'accessToken', refreshToken: 'refreshToken' },
}));
vi.mock('@/lib/auth/sessionUtility', () => ({
    getTokenFromCookie: (key: string) => (key === 'refreshToken' ? 'refresh-1' : 'token-1'),
    isTokenExpired: () => false,
    refreshTokens: vi.fn(),
}));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst-1' }));
vi.mock('@/services/invoice-service', () => ({
    getInvoiceDownloadUrl: (id: string) =>
        `https://api.example.com/admin-core-service/v1/invoices/${id}/download`,
}));
vi.mock('sonner', () => ({ toast: { error: vi.fn() } }));
vi.mock('@/components/core/dashboard-loader', () => ({
    DashboardLoader: () => <div>Loading the PDF</div>,
}));

// The real fetch path of '@/services/invoice-pdf' runs; only the network is replaced.
import { InvoicePreviewDialog } from './invoice-preview-dialog';

const linkOf = (id: string) =>
    `https://api.example.com/admin-core-service/v1/invoices/${id}/download?as=link`;
/** A storage address our API names in its answer. */
const NAMED = 'https://files.example.com/invoices/inv-1.pdf?signature=abc';
/** A storage address the invoice list supplied. */
const STORED = 'https://files.example.com/inv-2.pdf';

const SIGNED = { Authorization: 'Bearer token-1', clientId: 'inst-1' };

type Reply = () => Response;

const file: Reply = () =>
    new Response(new Blob(['%PDF-1.7']), {
        status: 200,
        headers: { 'Content-Type': 'application/pdf' },
    });
const address = (url: string): Reply => {
    return () =>
        new Response(JSON.stringify({ url }), {
            status: 200,
            headers: { 'Content-Type': 'application/json' },
        });
};
const refusal = (status: number): Reply => {
    return () => new Response(null, { status });
};
/** No HTTP answer at all: what a browser reports when it blocks a request. */
const blocked: Reply = () => {
    throw new TypeError('Failed to fetch');
};

describe('the invoice preview', () => {
    const fetchMock = vi.fn<(url: string, init?: RequestInit) => Promise<Response>>();
    const openMock = vi.fn();
    const createObjectURL = URL.createObjectURL;
    const revokeObjectURL = URL.revokeObjectURL;
    /** Requests to an address the test did not script. */
    let unscripted: string[] = [];

    /** What each address answers. */
    const answers = (table: Record<string, Reply>) => {
        fetchMock.mockImplementation(async (url) => {
            const reply = table[url];
            if (!reply) {
                unscripted.push(url);
                throw new Error(`No answer scripted for ${url}`);
            }
            return reply();
        });
    };
    /** Every request made, in order: where it went and what it carried. */
    const sent = () => fetchMock.mock.calls.map(([url, init]) => ({ url, headers: init?.headers }));

    const failed = () => screen.findByText('Could not load the invoice PDF for preview.');
    const button = (name: string) => screen.queryByRole('button', { name });

    beforeEach(() => {
        fetchMock.mockReset();
        openMock.mockReset();
        unscripted = [];
        vi.stubGlobal('fetch', fetchMock);
        vi.stubGlobal('open', openMock);
        URL.createObjectURL = () => 'blob:pdf';
        URL.revokeObjectURL = () => undefined;
    });

    afterEach(() => {
        vi.unstubAllGlobals();
        URL.createObjectURL = createObjectURL;
        URL.revokeObjectURL = revokeObjectURL;
        expect(unscripted).toEqual([]);
    });

    it('shows the PDF fetched from the address our API names', async () => {
        answers({ [linkOf('inv-1')]: address(NAMED), [NAMED]: file });
        render(<InvoicePreviewDialog invoice={{ id: 'inv-1' }} onClose={() => {}} />);
        const frame = await screen.findByTitle('Invoice inv-1');
        expect(frame.getAttribute('src')).toBe('blob:pdf');
        expect(sent()).toEqual([
            { url: linkOf('inv-1'), headers: SIGNED },
            { url: NAMED, headers: {} },
        ]);
        expect(screen.queryByText('Could not load the invoice PDF for preview.')).toBeNull();
    });

    it('offers the address our API named in a new tab when it cannot be fetched', async () => {
        answers({ [linkOf('inv-1')]: address(NAMED), [NAMED]: blocked });
        render(<InvoicePreviewDialog invoice={{ id: 'inv-1' }} onClose={() => {}} />);
        await failed();
        expect(button('Try again')).toBeNull();
        const openInNewTab = button('Open in new tab');
        expect(openInNewTab).not.toBeNull();
        expect(openMock).not.toHaveBeenCalled();
        fireEvent.click(openInNewTab as HTMLElement);
        expect(openMock.mock.calls).toEqual([[NAMED, '_blank', 'noopener,noreferrer']]);
        // The new tab is the way on: nothing is fetched again.
        expect(sent()).toHaveLength(2);
    });

    it('offers another try, and no new tab, when only our API can serve the PDF', async () => {
        answers({ [linkOf('inv-1')]: refusal(403) });
        render(<InvoicePreviewDialog invoice={{ id: 'inv-1' }} onClose={() => {}} />);
        await failed();
        expect(button('Open in new tab')).toBeNull();
        expect(sent()).toEqual([{ url: linkOf('inv-1'), headers: SIGNED }]);

        answers({ [linkOf('inv-1')]: address(NAMED), [NAMED]: file });
        fireEvent.click(button('Try again') as HTMLElement);
        const frame = await screen.findByTitle('Invoice inv-1');
        expect(frame.getAttribute('src')).toBe('blob:pdf');
        // One click is one more load: our API again, then the address it names.
        expect(sent().map((request) => request.url)).toEqual([
            linkOf('inv-1'),
            linkOf('inv-1'),
            NAMED,
        ]);
        expect(openMock).not.toHaveBeenCalled();
    });

    it('offers a stored address in a new tab when it cannot be fetched', async () => {
        answers({ [STORED]: blocked });
        render(
            <InvoicePreviewDialog invoice={{ id: 'inv-2', pdf_url: STORED }} onClose={() => {}} />
        );
        await failed();
        expect(button('Try again')).toBeNull();
        fireEvent.click(button('Open in new tab') as HTMLElement);
        expect(openMock.mock.calls).toEqual([[STORED, '_blank', 'noopener,noreferrer']]);
        expect(sent()).toEqual([{ url: STORED, headers: {} }]);
    });

    it('does not offer one invoice the address named for another', async () => {
        answers({
            [linkOf('inv-1')]: address(NAMED),
            [NAMED]: blocked,
            [linkOf('inv-3')]: refusal(404),
        });
        const first = { id: 'inv-1' };
        const second = { id: 'inv-3' };
        const { rerender } = render(<InvoicePreviewDialog invoice={first} onClose={() => {}} />);
        await failed();
        expect(button('Open in new tab')).not.toBeNull();

        rerender(<InvoicePreviewDialog invoice={second} onClose={() => {}} />);
        await waitFor(() => expect(button('Try again')).not.toBeNull());
        expect(button('Open in new tab')).toBeNull();
        expect(openMock).not.toHaveBeenCalled();
    });
});

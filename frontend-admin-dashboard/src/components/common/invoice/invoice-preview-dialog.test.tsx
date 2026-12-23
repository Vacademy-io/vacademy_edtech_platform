import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';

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
/** The one it names for another invoice. */
const NAMED_FOR_INV_3 = 'https://files.example.com/invoices/inv-3.pdf?signature=def';
/** A storage address the invoice list supplied. */
const STORED = 'https://files.example.com/inv-2.pdf';

/** The question for the address of a PDF: signed, and following no redirect. */
const asked = (id: string) => ({
    url: linkOf(id),
    credentials: 'omit',
    headers: { Authorization: 'Bearer token-1', clientId: 'inst-1' },
    redirect: 'manual',
});
/** A storage address, fetched with nothing of ours. */
const fetched = (url: string) => ({
    url,
    credentials: 'omit',
    headers: {},
    redirect: undefined,
});

type Reply = () => Response | Promise<Response>;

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
    /** Every request made, in order: where it went, what it carried, what it does on a redirect. */
    const sent = () =>
        fetchMock.mock.calls.map(([url, init]) => ({
            url,
            credentials: init?.credentials,
            headers: init?.headers,
            redirect: init?.redirect,
        }));

    const FAILED = 'Could not load the invoice PDF for preview.';
    const failed = () => screen.findByText(FAILED);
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
        expect(sent()).toEqual([asked('inv-1'), fetched(NAMED)]);
        expect(screen.queryByText(FAILED)).toBeNull();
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
        expect(sent()).toEqual([asked('inv-1'), fetched(NAMED)]);
    });

    it.each([
        ['refuses', refusal(403)],
        ['names an address that cannot be used', address('javascript:alert(1)')],
    ])('offers another try, and no new tab, when our API %s', async (_name, reply) => {
        answers({ [linkOf('inv-1')]: reply });
        render(<InvoicePreviewDialog invoice={{ id: 'inv-1' }} onClose={() => {}} />);
        await failed();
        expect(button('Open in new tab')).toBeNull();
        expect(sent()).toEqual([asked('inv-1')]);

        answers({ [linkOf('inv-1')]: address(NAMED), [NAMED]: file });
        fireEvent.click(button('Try again') as HTMLElement);
        const frame = await screen.findByTitle('Invoice inv-1');
        expect(frame.getAttribute('src')).toBe('blob:pdf');
        // One click is one more load: our API again, then the address it names.
        expect(sent()).toEqual([asked('inv-1'), asked('inv-1'), fetched(NAMED)]);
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
        expect(sent()).toEqual([fetched(STORED)]);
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
        expect(sent()).toEqual([asked('inv-1'), fetched(NAMED), asked('inv-3')]);
    });

    it('takes no notice when an invoice it no longer shows fails late', async () => {
        let failFirst = () => {};
        let bringSecond = () => {};
        answers({
            [linkOf('inv-1')]: address(NAMED),
            [NAMED]: () =>
                new Promise((_resolve, reject) => {
                    failFirst = () => reject(new TypeError('Failed to fetch'));
                }),
            [linkOf('inv-3')]: address(NAMED_FOR_INV_3),
            [NAMED_FOR_INV_3]: () =>
                new Promise((resolve) => {
                    bringSecond = () => resolve(file());
                }),
        });
        const first = { id: 'inv-1' };
        const second = { id: 'inv-3' };
        const { rerender } = render(<InvoicePreviewDialog invoice={first} onClose={() => {}} />);
        await waitFor(() => expect(sent()).toHaveLength(2));
        rerender(<InvoicePreviewDialog invoice={second} onClose={() => {}} />);
        await waitFor(() => expect(sent()).toHaveLength(4));

        // The first one fails while the second is on its way: the second goes on loading.
        await act(async () => failFirst());
        expect(screen.queryByText('Loading the PDF')).not.toBeNull();
        expect(screen.queryByText(FAILED)).toBeNull();

        await act(async () => bringSecond());
        const frame = await screen.findByTitle('Invoice inv-3');
        expect(frame.getAttribute('src')).toBe('blob:pdf');
        expect(screen.queryByText(FAILED)).toBeNull();
        expect(button('Open in new tab')).toBeNull();
        expect(sent()).toEqual([
            asked('inv-1'),
            fetched(NAMED),
            asked('inv-3'),
            fetched(NAMED_FOR_INV_3),
        ]);
    });

    it('takes no notice when the PDF of an invoice it no longer shows arrives late', async () => {
        let count = 0;
        const released: string[] = [];
        URL.createObjectURL = () => `blob:pdf-${++count}`;
        URL.revokeObjectURL = (url) => {
            released.push(url);
        };
        let bringFirst = () => {};
        answers({
            [linkOf('inv-1')]: address(NAMED),
            [NAMED]: () =>
                new Promise((resolve) => {
                    bringFirst = () => resolve(file());
                }),
            [linkOf('inv-3')]: address(NAMED_FOR_INV_3),
            [NAMED_FOR_INV_3]: file,
        });
        const first = { id: 'inv-1' };
        const second = { id: 'inv-3' };
        const { rerender } = render(<InvoicePreviewDialog invoice={first} onClose={() => {}} />);
        await waitFor(() => expect(sent()).toHaveLength(2));
        rerender(<InvoicePreviewDialog invoice={second} onClose={() => {}} />);
        const frame = await screen.findByTitle('Invoice inv-3');
        expect(frame.getAttribute('src')).toBe('blob:pdf-1');

        // The first one arrives while the second is shown: it is released, and the second stays.
        await act(async () => bringFirst());
        await waitFor(() => expect(released).toEqual(['blob:pdf-2']));
        expect(screen.getByTitle('Invoice inv-3').getAttribute('src')).toBe('blob:pdf-1');
    });
});

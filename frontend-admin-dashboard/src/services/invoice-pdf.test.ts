import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const h = vi.hoisted(() => ({
    baseUrl: 'https://api.example.com',
    token: 'token-1' as string | null,
    refreshToken: 'refresh-1' as string | null,
    expired: false,
    instituteId: 'inst-1' as string | undefined,
    refreshTokens: vi.fn(),
    toastError: vi.fn(),
}));

vi.mock('@/constants/urls', () => ({
    get BASE_URL() {
        return h.baseUrl;
    },
}));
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
        `${h.baseUrl}/admin-core-service/v1/invoices/${id}/download`,
}));
vi.mock('sonner', () => ({ toast: { error: h.toastError } }));

import {
    downloadInvoicePdf,
    fetchInvoicePdfObjectUrl,
    invoicePdfNewTabUrl,
    shareInvoiceOnWhatsApp,
    storedInvoicePdfUrl,
} from './invoice-pdf';

/** Our download route, and the same route asked for the address of the file. */
const ROUTE = 'https://api.example.com/admin-core-service/v1/invoices/inv-1/download';
const LINK = `${ROUTE}?as=link`;
/** A storage address our API names in its answer. */
const NAMED = 'https://files.example.com/invoices/inv-1.pdf?signature=abc';
/** A storage address the invoice list supplied. */
const STORED = 'https://files.example.com/inv-1.pdf';

const SIGNED = { Authorization: 'Bearer token-1', clientId: 'inst-1' };
const SIGN_IN_ONLY = { Authorization: 'Bearer token-1' };

type Reply = () => Response;

const file = (bytes: string, type: string | null = 'application/pdf'): Reply => {
    return () =>
        new Response(new Blob([bytes]), {
            status: 200,
            headers: type ? { 'Content-Type': type } : {},
        });
};
/** The answer that names the address, under a media type or under none. */
const address = (url: unknown, type: string | null = 'application/json'): Reply =>
    file(JSON.stringify({ url }), type);
const json = (body: string): Reply => {
    return () =>
        new Response(body, { status: 200, headers: { 'Content-Type': 'application/json' } });
};
const refusal = (status: number): Reply => {
    return () => new Response(null, { status });
};
/** No HTTP answer at all: what a browser reports when it blocks a request. */
const blocked: Reply = () => {
    throw new TypeError('Failed to fetch');
};
/** A redirect the request did not follow: all a browser shows of one is that it happened. */
const redirected: Reply = () =>
    ({
        type: 'opaqueredirect',
        ok: false,
        status: 0,
        headers: new Headers(),
    }) as unknown as Response;
/** An answer that starts well and whose body never arrives whole. */
const cutShort: Reply = () =>
    ({
        ok: true,
        status: 200,
        headers: new Headers({ 'Content-Type': 'application/pdf' }),
        blob: () => Promise.reject(new TypeError('network error')),
    }) as unknown as Response;

/** JSON answers that name no address to use. */
const NO_USABLE_ADDRESS = [
    ['no address', '{}'],
    ['an empty address', '{"url":""}'],
    ['a null address', '{"url":null}'],
    ['an address that is not text', '{"url":42}'],
    ['an address inside a list', '{"url":["https://files.example.com/inv-1.pdf"]}'],
    ['a relative address', '{"url":"/files/inv-1.pdf"}'],
    ['a script address', '{"url":"javascript:alert(1)"}'],
    ['a data address', '{"url":"data:application/pdf;base64,JVBERi0="}'],
    ['a blob address', '{"url":"blob:https://files.example.com/1b2c"}'],
    ['a file address', '{"url":"file:///tmp/inv-1.pdf"}'],
    ['an ftp address', '{"url":"ftp://files.example.com/inv-1.pdf"}'],
    ['an address with a user name', '{"url":"https://user@files.example.com/inv-1.pdf"}'],
    ['an address with a password', '{"url":"https://:secret@files.example.com/inv-1.pdf"}'],
    ['a list', '["https://files.example.com/inv-1.pdf"]'],
    ['bare text', '"https://files.example.com/inv-1.pdf"'],
    ['null', 'null'],
    ['a body that is not JSON', 'not json'],
] as const;

const setPage = (url: string) =>
    (window as unknown as { happyDOM: { setURL: (url: string) => void } }).happyDOM.setURL(url);

describe('an invoice PDF', () => {
    const fetchMock = vi.fn<(url: string, init?: RequestInit) => Promise<Response>>();
    const openMock = vi.fn();
    const createObjectURL = URL.createObjectURL;
    const revokeObjectURL = URL.revokeObjectURL;
    const page = window.location.href;
    /** Every blob an object URL was made of. */
    let made: Blob[] = [];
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
    /** A request as it must be: only the question for the address refuses to follow a redirect. */
    const to = (url: string, headers: Record<string, string>) => ({
        url,
        credentials: 'omit',
        headers,
        redirect: url.endsWith('?as=link') ? 'manual' : undefined,
    });
    const madeOf = async () => Promise.all(made.map((blob) => blob.text()));

    beforeEach(() => {
        h.baseUrl = 'https://api.example.com';
        h.token = 'token-1';
        h.refreshToken = 'refresh-1';
        h.expired = false;
        h.instituteId = 'inst-1';
        h.refreshTokens.mockReset();
        h.toastError.mockReset();
        fetchMock.mockReset();
        openMock.mockReset();
        made = [];
        unscripted = [];
        vi.stubGlobal('fetch', fetchMock);
        vi.stubGlobal('open', openMock);
        URL.createObjectURL = (blob) => {
            made.push(blob as Blob);
            return 'blob:pdf';
        };
        URL.revokeObjectURL = () => undefined;
    });

    afterEach(() => {
        vi.unstubAllGlobals();
        URL.createObjectURL = createObjectURL;
        URL.revokeObjectURL = revokeObjectURL;
        setPage(page);
        expect(unscripted).toEqual([]);
        // The sign-in travels in headers only, never in an address that is fetched or opened.
        const addresses = [...sent().map(({ url }) => url), ...openMock.mock.calls.map(String)];
        for (const url of addresses) {
            expect(url).not.toContain('token-');
            expect(url).not.toContain('inst-1');
        }
    });

    describe('with no stored address, through our own API', () => {
        it('asks for the address of the file signed, then fetches that address clean', async () => {
            answers({ [LINK]: address(NAMED), [NAMED]: file('from storage') });
            await expect(fetchInvoicePdfObjectUrl({ id: 'inv-1' })).resolves.toBe('blob:pdf');
            expect(sent()).toEqual([to(LINK, SIGNED), to(NAMED, {})]);
            expect(await madeOf()).toEqual(['from storage']);
            expect(h.refreshTokens).not.toHaveBeenCalled();
        });

        it.each([
            'application/json;charset=UTF-8',
            'Application/JSON; charset=utf-8',
            'text/json',
            'application/vnd.invoice+json',
            'text/plain',
            'text/html',
            'application/octet-stream',
            'application/pdf',
            null,
        ])('reads the address from an answer typed %s', async (type) => {
            answers({ [LINK]: address(NAMED, type), [NAMED]: file('from storage') });
            await fetchInvoicePdfObjectUrl({ id: 'inv-1' });
            expect(sent()).toEqual([to(LINK, SIGNED), to(NAMED, {})]);
        });

        it('sends the named address no header even when it is on our own API', async () => {
            const onOurApi = 'https://api.example.com/files/inv-1.pdf';
            answers({ [LINK]: address(onOurApi), [onOurApi]: file('from our host') });
            await fetchInvoicePdfObjectUrl({ id: 'inv-1' });
            expect(sent()).toEqual([to(LINK, SIGNED), to(onOurApi, {})]);
        });

        it('accepts a plain http address', async () => {
            const plain = 'http://files.example.com/inv-1.pdf';
            answers({ [LINK]: address(plain), [plain]: file('over http') });
            await fetchInvoicePdfObjectUrl({ id: 'inv-1' });
            expect(sent()).toEqual([to(LINK, SIGNED), to(plain, {})]);
        });

        it('fetches the address as it was checked, not as the page would read it', async () => {
            const checked = 'https://files.example.com/inv-1.pdf';
            answers({
                [LINK]: address('https:files.example.com/inv-1.pdf'),
                [checked]: file('from storage'),
            });
            await fetchInvoicePdfObjectUrl({ id: 'inv-1' });
            expect(sent()).toEqual([to(LINK, SIGNED), to(checked, {})]);
        });

        it.each(NO_USABLE_ADDRESS)(
            'fails on a JSON answer with %s, fetches nothing else and offers no new tab',
            async (_name, body) => {
                answers({ [LINK]: json(body) });
                const failure = await fetchInvoicePdfObjectUrl({ id: 'inv-1' }).catch((e) => e);
                expect((failure as Error).message).toBe('Invoice PDF answer is not usable');
                expect(sent()).toEqual([to(LINK, SIGNED)]);
                expect(made).toEqual([]);
                expect(invoicePdfNewTabUrl({ id: 'inv-1' }, failure)).toBeNull();
            }
        );

        it.each([
            ['application/pdf'],
            ['application/octet-stream'],
            ['binary/octet-stream'],
            ['application/json'],
            [null],
        ])(
            'uses the body as the PDF when the answer is the file itself (type %s)',
            async (type) => {
                answers({ [LINK]: file('%PDF-1.7 from our API', type) });
                await expect(fetchInvoicePdfObjectUrl({ id: 'inv-1' })).resolves.toBe('blob:pdf');
                expect(sent()).toEqual([to(LINK, SIGNED)]);
                expect(await madeOf()).toEqual(['%PDF-1.7 from our API']);
                expect(made[0]?.type).toBe('application/pdf');
            }
        );

        it.each([
            ['a web page', '<!doctype html><title>Sign in</title>', 'text/html'],
            ['empty', '', null],
            ['text sent as a PDF', 'not a pdf', 'application/pdf'],
            ['a PDF that does not start at once', ' %PDF-1.7', 'application/pdf'],
            ['less than the start of a PDF', '%PDF', 'application/pdf'],
            ['a script address sent as text', '{"url":"javascript:alert(1)"}', 'text/plain'],
        ])(
            'fails when the body is %s, fetches nothing else and offers no new tab',
            async (_name, body, type) => {
                answers({ [LINK]: file(body, type) });
                const failure = await fetchInvoicePdfObjectUrl({ id: 'inv-1' }).catch((e) => e);
                expect((failure as Error).message).toBe('Invoice PDF answer is not usable');
                expect(sent()).toEqual([to(LINK, SIGNED)]);
                expect(made).toEqual([]);
                expect(invoicePdfNewTabUrl({ id: 'inv-1' }, failure)).toBeNull();
            }
        );

        it('fails when the answer is cut short, and does not ask again', async () => {
            answers({ [LINK]: cutShort, [ROUTE]: file('never asked') });
            const failure = await fetchInvoicePdfObjectUrl({ id: 'inv-1' }).catch((e) => e);
            expect(failure).toBeInstanceOf(Error);
            expect(sent()).toEqual([to(LINK, SIGNED)]);
            expect(invoicePdfNewTabUrl({ id: 'inv-1' }, failure)).toBeNull();
        });

        describe.each([
            ['the answer is a redirect', redirected],
            ['there is no HTTP answer', blocked],
        ])('when %s', (_name, first) => {
            it('asks once more with the sign-in alone', async () => {
                answers({ [LINK]: first, [ROUTE]: file('the plain way') });
                await expect(fetchInvoicePdfObjectUrl({ id: 'inv-1' })).resolves.toBe('blob:pdf');
                expect(sent()).toEqual([to(LINK, SIGNED), to(ROUTE, SIGN_IN_ONLY)]);
                expect(await madeOf()).toEqual(['the plain way']);
            });

            it('asks no third time when the second request is blocked too', async () => {
                answers({ [LINK]: first, [ROUTE]: blocked });
                const failure = await fetchInvoicePdfObjectUrl({ id: 'inv-1' }).catch((e) => e);
                expect(failure).toBeInstanceOf(Error);
                expect(sent()).toEqual([to(LINK, SIGNED), to(ROUTE, SIGN_IN_ONLY)]);
                expect(invoicePdfNewTabUrl({ id: 'inv-1' }, failure)).toBeNull();
            });

            it('asks no third time when the second request is refused', async () => {
                answers({ [LINK]: first, [ROUTE]: refusal(403) });
                await expect(fetchInvoicePdfObjectUrl({ id: 'inv-1' })).rejects.toThrow('403');
                expect(sent()).toEqual([to(LINK, SIGNED), to(ROUTE, SIGN_IN_ONLY)]);
            });

            it('repeats the renewed sign-in, without renewing it again', async () => {
                h.expired = true;
                h.refreshTokens.mockImplementation(async () => {
                    h.token = 'token-2';
                });
                answers({ [LINK]: first, [ROUTE]: file('the plain way') });
                await fetchInvoicePdfObjectUrl({ id: 'inv-1' });
                expect(sent()).toEqual([
                    to(LINK, { Authorization: 'Bearer token-2', clientId: 'inst-1' }),
                    to(ROUTE, { Authorization: 'Bearer token-2' }),
                ]);
                expect(h.refreshTokens).toHaveBeenCalledTimes(1);
            });

            it('asks once more with no header when there is no sign-in', async () => {
                h.token = null;
                answers({ [LINK]: first, [ROUTE]: refusal(401) });
                await expect(fetchInvoicePdfObjectUrl({ id: 'inv-1' })).rejects.toThrow('401');
                expect(sent()).toEqual([to(LINK, { clientId: 'inst-1' }), to(ROUTE, {})]);
            });
        });

        it.each([401, 403, 404, 500, 503])(
            'takes HTTP %i as the answer and does not ask again',
            async (status) => {
                answers({ [LINK]: refusal(status), [ROUTE]: file('never asked') });
                const failure = await fetchInvoicePdfObjectUrl({ id: 'inv-1' }).catch((e) => e);
                expect(failure).toBeInstanceOf(Error);
                expect((failure as Error).message).toBe(`Invoice PDF fetch failed (${status})`);
                expect(sent()).toEqual([to(LINK, SIGNED)]);
                expect(invoicePdfNewTabUrl({ id: 'inv-1' }, failure)).toBeNull();
            }
        );

        it.each([
            ['blocked', blocked],
            ['refused', refusal(403)],
            ['cut short', cutShort],
        ])(
            'names the address when the fetch of it is %s, and does not go back to our API',
            async (_name, reply) => {
                answers({ [LINK]: address(NAMED), [NAMED]: reply, [ROUTE]: file('never asked') });
                const failure = await fetchInvoicePdfObjectUrl({ id: 'inv-1' }).catch((e) => e);
                expect(failure).toBeInstanceOf(Error);
                expect(sent()).toEqual([to(LINK, SIGNED), to(NAMED, {})]);
                expect(invoicePdfNewTabUrl({ id: 'inv-1' }, failure)).toBe(NAMED);
            }
        );
    });

    describe('signed for our own API', () => {
        it('leaves out what it does not have', async () => {
            h.token = null;
            h.instituteId = undefined;
            answers({ [LINK]: address(NAMED), [NAMED]: file('from storage') });
            await fetchInvoicePdfObjectUrl({ id: 'inv-1' });
            expect(sent()).toEqual([to(LINK, {}), to(NAMED, {})]);
        });

        it('sends no clientId when no institute is chosen', async () => {
            h.instituteId = undefined;
            answers({ [LINK]: address(NAMED), [NAMED]: file('from storage') });
            await fetchInvoicePdfObjectUrl({ id: 'inv-1' });
            expect(sent()).toEqual([to(LINK, SIGN_IN_ONLY), to(NAMED, {})]);
        });

        it('renews an expired sign-in before the request', async () => {
            h.expired = true;
            h.refreshTokens.mockImplementation(async () => {
                h.token = 'token-2';
            });
            answers({ [LINK]: address(NAMED), [NAMED]: file('from storage') });
            await fetchInvoicePdfObjectUrl({ id: 'inv-1' });
            expect(h.refreshTokens).toHaveBeenCalledWith('refresh-1');
            expect(sent()).toEqual([
                to(LINK, { Authorization: 'Bearer token-2', clientId: 'inst-1' }),
                to(NAMED, {}),
            ]);
        });

        it('sends the request as it is when the sign-in cannot be renewed', async () => {
            h.expired = true;
            h.refreshTokens.mockRejectedValue(new Error('offline'));
            answers({ [LINK]: address(NAMED), [NAMED]: file('from storage') });
            await fetchInvoicePdfObjectUrl({ id: 'inv-1' });
            expect(sent()).toEqual([to(LINK, SIGNED), to(NAMED, {})]);
        });
    });

    describe('with a stored address', () => {
        it('fetches the stored address clean and asks our API nothing', async () => {
            answers({ [STORED]: file('stored file') });
            await expect(fetchInvoicePdfObjectUrl({ id: 'inv-1', pdf_url: STORED })).resolves.toBe(
                'blob:pdf'
            );
            expect(sent()).toEqual([to(STORED, {})]);
            expect(await madeOf()).toEqual(['stored file']);
        });

        it('fails when storage refuses, and names the stored address', async () => {
            answers({ [STORED]: refusal(403) });
            const invoice = { id: 'inv-1', pdfUrl: STORED };
            const failure = await fetchInvoicePdfObjectUrl(invoice).catch((e) => e);
            expect((failure as Error).message).toBe('Invoice PDF fetch failed (403)');
            expect(sent()).toEqual([to(STORED, {})]);
            expect(invoicePdfNewTabUrl(invoice, failure)).toBe(STORED);
        });

        // Which address counts as our own API decides where the sign-in may go.
        it.each([
            ['on our host but another port', 'https://api.example.com:8443/inv-1.pdf'],
            ['on our host but another scheme', 'http://api.example.com/inv-1.pdf'],
            ['on a host that only begins like ours', 'https://api.example.com.example.org/a.pdf'],
            ['that carries our host as a user name', 'https://api.example.com@example.org/a.pdf'],
            ['relative, on a page that is not our API', '/files/inv-1.pdf'],
            ['that cannot be parsed', 'https://[not-a-host/inv-1.pdf'],
        ])('sends no header to a stored address %s', async (_name, stored) => {
            setPage('https://app.example.com/manage-payments');
            answers({ [stored]: file('stored file') });
            await fetchInvoicePdfObjectUrl({ id: 'inv-1', pdf_url: stored });
            expect(sent()).toEqual([to(stored, {})]);
        });

        it.each([
            ['on our origin', 'https://api.example.com/files/inv-1.pdf'],
            [
                'on our origin with its default port spelled out',
                'https://api.example.com:443/a.pdf',
            ],
            ['on our origin in another letter case', 'HTTPS://API.EXAMPLE.COM/a.pdf'],
        ])('signs a stored address %s', async (_name, stored) => {
            answers({ [stored]: file('stored file') });
            await fetchInvoicePdfObjectUrl({ id: 'inv-1', pdf_url: stored });
            expect(sent()).toEqual([to(stored, SIGNED)]);
        });

        it('signs a relative stored address when the page is on our API', async () => {
            setPage('https://api.example.com/manage-payments');
            answers({ '/files/inv-1.pdf': file('stored file') });
            await fetchInvoicePdfObjectUrl({ id: 'inv-1', pdf_url: '/files/inv-1.pdf' });
            expect(sent()).toEqual([to('/files/inv-1.pdf', SIGNED)]);
        });
    });

    describe('when our API has an opaque origin', () => {
        const OPAQUE_ROUTE = 'capacitor://localhost/admin-core-service/v1/invoices/inv-1/download';

        beforeEach(() => {
            h.baseUrl = 'capacitor://localhost';
        });

        it('sends no header to a stored address whose origin is opaque too', async () => {
            const stored = 'data:application/pdf;base64,JVBERi0=';
            answers({ [stored]: file('stored file') });
            await fetchInvoicePdfObjectUrl({ id: 'inv-1', pdf_url: stored });
            expect(sent()).toEqual([to(stored, {})]);
        });

        it('sends no header to an address under the same opaque scheme and host', async () => {
            const stored = 'capacitor://localhost/files/inv-1.pdf';
            answers({ [stored]: file('stored file') });
            await fetchInvoicePdfObjectUrl({ id: 'inv-1', pdf_url: stored });
            expect(sent()).toEqual([to(stored, {})]);
        });

        it('sends no header to the download route either', async () => {
            answers({ [`${OPAQUE_ROUTE}?as=link`]: refusal(403) });
            await expect(fetchInvoicePdfObjectUrl({ id: 'inv-1' })).rejects.toThrow('403');
            expect(sent()).toEqual([to(`${OPAQUE_ROUTE}?as=link`, {})]);
        });
    });

    describe('downloaded', () => {
        const clicks = () => {
            const clicked: { href: string; download: string }[] = [];
            const click = vi
                .spyOn(HTMLAnchorElement.prototype, 'click')
                .mockImplementation(function (this: HTMLAnchorElement) {
                    clicked.push({ href: this.href, download: this.download });
                });
            return { clicked, restore: () => click.mockRestore() };
        };

        it('saves the file under the invoice number', async () => {
            answers({ [LINK]: address(NAMED), [NAMED]: file('from storage') });
            const { clicked, restore } = clicks();
            await downloadInvoicePdf({ id: 'inv-1', invoice_number: 'INV/2026/0001' });
            restore();
            expect(clicked).toEqual([{ href: 'blob:pdf', download: 'Invoice-INV-2026-0001.pdf' }]);
            expect(sent()).toEqual([to(LINK, SIGNED), to(NAMED, {})]);
            expect(openMock).not.toHaveBeenCalled();
            expect(h.toastError).not.toHaveBeenCalled();
        });

        it('opens nothing when our own API refuses: a new tab could not sign in', async () => {
            answers({ [LINK]: refusal(403) });
            await downloadInvoicePdf({ id: 'inv-1' });
            expect(sent()).toEqual([to(LINK, SIGNED)]);
            expect(openMock).not.toHaveBeenCalled();
            expect(h.toastError).toHaveBeenCalledTimes(1);
        });

        it.each(NO_USABLE_ADDRESS)(
            'opens nothing when our own API answers with %s',
            async (_name, body) => {
                answers({ [LINK]: json(body) });
                await downloadInvoicePdf({ id: 'inv-1' });
                expect(sent()).toEqual([to(LINK, SIGNED)]);
                expect(openMock).not.toHaveBeenCalled();
                expect(h.toastError).toHaveBeenCalledTimes(1);
            }
        );

        it('opens nothing when our own API cannot be reached either way', async () => {
            answers({ [LINK]: blocked, [ROUTE]: blocked });
            await downloadInvoicePdf({ id: 'inv-1' });
            expect(sent()).toEqual([to(LINK, SIGNED), to(ROUTE, SIGN_IN_ONLY)]);
            expect(openMock).not.toHaveBeenCalled();
            expect(h.toastError).toHaveBeenCalledTimes(1);
        });

        it('opens the address our API named in a new tab when it cannot be fetched', async () => {
            answers({ [LINK]: address(NAMED), [NAMED]: blocked });
            await downloadInvoicePdf({ id: 'inv-1' });
            expect(sent()).toEqual([to(LINK, SIGNED), to(NAMED, {})]);
            expect(openMock.mock.calls).toEqual([[NAMED, '_blank', 'noopener,noreferrer']]);
            expect(h.toastError).not.toHaveBeenCalled();
        });

        it('opens a stored address in a new tab when it cannot be fetched', async () => {
            answers({ [STORED]: blocked });
            await downloadInvoicePdf({ id: 'inv-1', pdfUrl: STORED });
            expect(sent()).toEqual([to(STORED, {})]);
            expect(openMock.mock.calls).toEqual([[STORED, '_blank', 'noopener,noreferrer']]);
            expect(h.toastError).not.toHaveBeenCalled();
        });
    });

    describe('shared', () => {
        const shareMock = vi.fn<(data: ShareData) => Promise<void>>();
        const details = (invoice: { id: string; invoice_number?: string; pdf_url?: string }) => ({
            invoice,
            recipientName: 'Learner',
            amountLabel: '₹100.00',
            paymentLink: 'https://pay.example.com/p/1',
        });
        const sharedFile = async () => {
            const shared = shareMock.mock.calls[0]?.[0];
            const [first] = shared?.files ?? [];
            return {
                count: shared?.files?.length,
                name: first?.name,
                type: first?.type,
                bytes: await first?.text(),
                text: shared?.text,
            };
        };
        const openedText = () => {
            const opened = String(openMock.mock.calls[0]?.[0] ?? '');
            return decodeURIComponent(opened.replace('https://wa.me/?text=', ''));
        };

        beforeEach(() => {
            shareMock.mockReset();
            shareMock.mockResolvedValue(undefined);
            vi.stubGlobal('navigator', { share: shareMock, canShare: () => true });
        });

        it('attaches the file fetched through the address our API names', async () => {
            answers({ [LINK]: address(NAMED), [NAMED]: file('from storage') });
            await expect(
                shareInvoiceOnWhatsApp(details({ id: 'inv-1', invoice_number: 'INV-1' }))
            ).resolves.toBe('file');
            expect(sent()).toEqual([to(LINK, SIGNED), to(NAMED, {})]);
            expect(await sharedFile()).toEqual({
                count: 1,
                name: 'Invoice-INV-1.pdf',
                type: 'application/pdf',
                bytes: 'from storage',
                text: 'Hi Learner, your invoice INV-1 for ₹100.00 is ready.\nPay here: https://pay.example.com/p/1',
            });
            expect(openMock).not.toHaveBeenCalled();
        });

        it('attaches the body when the answer is the file itself', async () => {
            answers({ [LINK]: file('%PDF-1.7 from our API') });
            await expect(shareInvoiceOnWhatsApp(details({ id: 'inv-1' }))).resolves.toBe('file');
            expect(sent()).toEqual([to(LINK, SIGNED)]);
            expect((await sharedFile()).bytes).toBe('%PDF-1.7 from our API');
        });

        it.each([
            ['the answer is a redirect', redirected],
            ['there is no HTTP answer', blocked],
        ])('asks once more with the sign-in alone when %s', async (_name, first) => {
            answers({ [LINK]: first, [ROUTE]: file('the plain way') });
            await expect(shareInvoiceOnWhatsApp(details({ id: 'inv-1' }))).resolves.toBe('file');
            expect(sent()).toEqual([to(LINK, SIGNED), to(ROUTE, SIGN_IN_ONLY)]);
            expect((await sharedFile()).bytes).toBe('the plain way');
        });

        it('fetches a stored address clean', async () => {
            answers({ [STORED]: file('stored file') });
            await expect(
                shareInvoiceOnWhatsApp(details({ id: 'inv-1', pdf_url: STORED }))
            ).resolves.toBe('file');
            expect(sent()).toEqual([to(STORED, {})]);
            expect((await sharedFile()).bytes).toBe('stored file');
        });

        it('shares a link instead when our API refuses, without asking again', async () => {
            answers({ [LINK]: refusal(403) });
            await expect(shareInvoiceOnWhatsApp(details({ id: 'inv-1' }))).resolves.toBe('link');
            expect(sent()).toEqual([to(LINK, SIGNED)]);
            expect(shareMock).not.toHaveBeenCalled();
            expect(openMock).toHaveBeenCalledTimes(1);
            expect(openedText()).toBe(
                'Hi Learner, your invoice inv-1 for ₹100.00 is ready.\nPay here: https://pay.example.com/p/1'
            );
        });

        it('shares a link with the stored address when that address cannot be fetched', async () => {
            answers({ [STORED]: blocked });
            await expect(
                shareInvoiceOnWhatsApp(details({ id: 'inv-1', pdf_url: STORED }))
            ).resolves.toBe('link');
            expect(sent()).toEqual([to(STORED, {})]);
            expect(openedText()).toContain(`Invoice PDF: ${STORED}`);
        });

        it('opens nothing when the share sheet is dismissed', async () => {
            shareMock.mockRejectedValue(new DOMException('dismissed', 'AbortError'));
            answers({ [LINK]: address(NAMED), [NAMED]: file('from storage') });
            await expect(shareInvoiceOnWhatsApp(details({ id: 'inv-1' }))).resolves.toBe('file');
            expect(sent()).toEqual([to(LINK, SIGNED), to(NAMED, {})]);
            expect(openMock).not.toHaveBeenCalled();
        });

        it('fetches nothing where files cannot be shared, and shares a link', async () => {
            vi.stubGlobal('navigator', {});
            answers({});
            await expect(shareInvoiceOnWhatsApp(details({ id: 'inv-1' }))).resolves.toBe('link');
            expect(sent()).toEqual([]);
            expect(openMock).toHaveBeenCalledTimes(1);
        });
    });

    describe('offered in a new tab after a failed fetch', () => {
        it('is the stored address when the failure names none', () => {
            const invoice = { id: 'inv-1', pdf_url: null, pdfUrl: STORED };
            expect(invoicePdfNewTabUrl(invoice, new Error('not from the fetch'))).toBe(STORED);
            expect(invoicePdfNewTabUrl(invoice, undefined)).toBe(STORED);
        });

        it('is nothing for an invoice only our API can serve', () => {
            expect(invoicePdfNewTabUrl({ id: 'inv-1' }, new Error('refused'))).toBeNull();
            expect(invoicePdfNewTabUrl({ id: 'inv-1' }, { address: NAMED })).toBeNull();
        });
    });

    it('knows a stored address from none', () => {
        expect(storedInvoicePdfUrl({ id: 'inv-1' })).toBeNull();
        expect(storedInvoicePdfUrl({ id: 'inv-1', pdf_url: null, pdfUrl: STORED })).toBe(STORED);
    });
});

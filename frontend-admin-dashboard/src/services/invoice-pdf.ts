/**
 * Shared helpers for working with an invoice's PDF: resolving its URL, fetching it,
 * downloading it under a meaningful filename, previewing it inline, and sharing it.
 *
 * These live here (not in a route-local service) because three separate surfaces need
 * them — the learner side-view invoice list, the sub-org analytics invoice list, and the
 * Create-Invoice success screen — and they were previously duplicated/inconsistent
 * (some call sites used a raw `window.open`, which saves the file under an opaque S3
 * key name instead of the invoice number).
 */

import { toast } from 'sonner';

import { getInvoiceDownloadUrl } from '@/services/invoice-service';
import { BASE_URL } from '@/constants/urls';
import { signedInHeaders } from '@/lib/auth/signed-in-headers';

/** The subset of an invoice any of the list/summary shapes can supply. */
export interface InvoicePdfSource {
    id: string;
    invoice_number?: string;
    /** camelCase variant used by the sub-org InvoiceSummary shape. */
    invoiceNumber?: string;
    pdf_url?: string | null;
    pdfUrl?: string | null;
    pdf_file_id?: string | null;
    pdfFileId?: string | null;
}

function invoiceNumberOf(invoice: InvoicePdfSource): string {
    return invoice.invoice_number || invoice.invoiceNumber || invoice.id;
}

/**
 * Filename for a downloaded invoice PDF — named by invoice number so a folder of
 * downloads is actually identifiable (`Invoice-INV-20260709-0001.pdf`) rather than
 * carrying the storage key. Strips characters that are illegal in filenames on
 * Windows/macOS so the download can't be silently rejected.
 */
export function buildInvoiceFilename(invoice: InvoicePdfSource): string {
    const safe = invoiceNumberOf(invoice).replace(/[/\\?%*:|"<>]/g, '-');
    return `Invoice-${safe}.pdf`;
}

/**
 * The invoice's stored PDF address, when the list supplied one. It is a storage address that
 * opens without a sign-in: the only kind of address a new tab or a plain link can use.
 */
export function storedInvoicePdfUrl(invoice: InvoicePdfSource): string | null {
    return invoice.pdf_url || invoice.pdfUrl || null;
}

/**
 * Whether the address is on our own API: the same origin, not the same first characters.
 * An opaque origin serialises to "null" whatever the address, so two of them would compare
 * equal: it never counts as ours.
 */
function isOwnApi(url: string): boolean {
    try {
        const page = typeof window !== 'undefined' ? window.location.href : undefined;
        const own = new URL(BASE_URL, page).origin;
        return own !== 'null' && new URL(url, page).origin === own;
    } catch {
        return false;
    }
}

/**
 * Headers for a PDF request, but only when the address is our own API.
 *
 * Our download route needs the sign-in, and the institute as `clientId`, like every request
 * of the shared axios client: the server decides the caller's roles for the institute that
 * header names, and can refuse a request without it. An expired sign-in is renewed first, as
 * the shared axios client does.
 *
 * Any other address gets no header. A storage address opens without a sign-in, and where it
 * is a signed address storage refuses a request that carries Authorization as well. A header
 * of ours on a request to storage also makes the browser ask storage first whether it may
 * send it (a CORS preflight), which storage is free to refuse. That is why the route is asked
 * for the address of the file instead of being followed to it: see
 * {@link fetchPdfThroughRoute}.
 */
async function pdfAuthHeaders(url: string): Promise<Record<string, string>> {
    if (!isOwnApi(url)) return {};
    return signedInHeaders();
}

/**
 * A PDF that could not be fetched. `address` is where a new tab can still open it: set when
 * the PDF has an address that needs no sign-in, null when only our own API can serve it.
 */
class InvoicePdfFetchError extends Error {
    readonly address: string | null;

    constructor(message: string, address: string | null = null) {
        super(message);
        this.name = 'InvoicePdfFetchError';
        this.address = address;
    }
}

/**
 * After a failed fetch: the address a new tab can open instead, or null. That is the address
 * the failure names (the stored one, or the one our API gave for the file), else the stored
 * one. Our own API route never is: a new tab sends no sign-in, so it would only show a
 * refusal.
 */
export function invoicePdfNewTabUrl(invoice: InvoicePdfSource, failure: unknown): string | null {
    const named = failure instanceof InvoicePdfFetchError ? failure.address : null;
    return named ?? storedInvoicePdfUrl(invoice);
}

/**
 * The bytes at one address. Any failure (blocked, refused, cut short) names `newTabAddress`,
 * so the caller knows whether a new tab can open the PDF instead.
 */
async function fetchPdfAt(
    address: string,
    headers: Record<string, string>,
    newTabAddress: string | null
): Promise<Blob> {
    try {
        const answer = await fetch(address, { credentials: 'omit', headers });
        if (!answer.ok) throw new Error(`Invoice PDF fetch failed (${answer.status})`);
        return await answer.blob();
    } catch (failure) {
        const message = failure instanceof Error ? failure.message : 'Invoice PDF fetch failed';
        throw new InvoicePdfFetchError(message, newTabAddress);
    }
}

/** What a PDF file starts with. */
const PDF_SIGNATURE = '%PDF-';

/** Whether the body is a PDF file, by its first bytes and not by the type it was sent under. */
async function isPdf(body: Blob): Promise<boolean> {
    return (await body.slice(0, PDF_SIGNATURE.length).text()) === PDF_SIGNATURE;
}

/**
 * The address in the text of a `{"url": …}` answer, or null when there is none to use. Only an
 * absolute http(s) address counts, and none that holds a user name or a password: fetch
 * refuses such an address. It is handed on in its parsed form, so the address that is fetched
 * or opened is the one that was checked: left as text, `https:host/file` would be read
 * against the page.
 */
function addressIn(text: string): string | null {
    try {
        const url = (JSON.parse(text) as { url?: unknown } | null)?.url;
        if (typeof url !== 'string') return null;
        const { protocol, username, password, href } = new URL(url);
        if (protocol !== 'http:' && protocol !== 'https:') return null;
        return username || password ? null : href;
    } catch {
        return null;
    }
}

/**
 * The PDF of an invoice with no stored address, through our own download route
 * (`/v1/invoices/{id}/download`, which also regenerates a missing file).
 *
 * The route is asked for the address of the file (`?as=link`) rather than for a redirect to
 * it, so the sign-in and `clientId` go to our API and the file itself is fetched clean. That
 * request follows no redirect: on the way to another host the browser drops Authorization
 * but keeps `clientId`.
 *
 *  - The answer is JSON with the address, whatever type it is sent under: the address is
 *    fetched like a stored one, with no header whatever its origin. If that fails, the
 *    failure names the address, which a new tab can open.
 *  - The answer is the file itself, from a server that streams it or an HTTP layer that
 *    followed a redirect all the same: the body is the PDF, and nothing more is fetched.
 *  - The answer is a body that is neither: it is not usable, and nothing more is fetched.
 *  - The answer is a redirect, from a server that does not know the parameter, or there is no
 *    HTTP answer: the route is asked once more, without the parameter and with the sign-in
 *    alone, and its redirect is followed. The browser drops Authorization on the way to
 *    storage. Chromium then sends a plain request at once. WebKit (Safari and the iOS app)
 *    first asks storage whether it may send Authorization, and sends the request, without
 *    it, only when storage agrees.
 *  - The answer is an HTTP error: that is the answer, and nothing is tried again.
 */
async function fetchPdfThroughRoute(route: string): Promise<Blob> {
    const link = `${route}?as=link`;
    const signed = await pdfAuthHeaders(link);
    const answer = await fetch(link, {
        credentials: 'omit',
        headers: signed,
        redirect: 'manual',
    }).catch(() => null);
    if (!answer || answer.type === 'opaqueredirect') {
        // Once more, and only once, without the parameter and `clientId`.
        const { Authorization } = signed;
        return fetchPdfAt(route, Authorization ? { Authorization } : {}, null);
    }
    if (!answer.ok) throw new InvoicePdfFetchError(`Invoice PDF fetch failed (${answer.status})`);
    const body = await answer.blob();
    if (await isPdf(body)) return body;
    const address = addressIn(await body.text());
    if (!address) throw new InvoicePdfFetchError('Invoice PDF answer is not usable');
    return fetchPdfAt(address, {}, address);
}

/**
 * The invoice's PDF as bytes: the one path the preview, the download and the share take.
 * A stored address is fetched directly. Without one our download route serves the file,
 * which also covers an invoice whose original upload failed.
 */
async function fetchInvoicePdf(invoice: InvoicePdfSource): Promise<Blob> {
    const stored = storedInvoicePdfUrl(invoice);
    if (stored) return fetchPdfAt(stored, await pdfAuthHeaders(stored), stored);
    return fetchPdfThroughRoute(getInvoiceDownloadUrl(invoice.id));
}

/**
 * Fetch the PDF and hand back an object URL suitable for an `<iframe src>`.
 *
 * Deliberately goes through a blob rather than pointing the iframe at the S3 URL
 * directly: if the stored object carries `Content-Disposition: attachment`, an iframe
 * pointed at it would trigger a *download* instead of rendering. A `blob:` URL of an
 * `application/pdf` blob always renders in the browser's built-in viewer.
 *
 * Caller owns the returned URL and must `URL.revokeObjectURL` it when done.
 * Throws if the PDF can't be fetched (e.g. CORS, or the server refuses) so the caller can
 * say so, and offer a new tab when {@link invoicePdfNewTabUrl} has an address for it.
 */
export async function fetchInvoicePdfObjectUrl(invoice: InvoicePdfSource): Promise<string> {
    const blob = await fetchInvoicePdf(invoice);
    // Force the PDF media type — some storage backends serve octet-stream, which the
    // browser would offer to download rather than render.
    return URL.createObjectURL(
        blob.type === 'application/pdf' ? blob : new Blob([blob], { type: 'application/pdf' })
    );
}

/**
 * Download the invoice PDF under its invoice-number filename. Fetches as a blob so the
 * `download` attribute is honoured (a cross-origin `<a download>` is ignored by
 * browsers, which is why a plain anchor/`window.open` can't control the filename).
 * If the fetch fails and the PDF has an address that needs no sign-in, that address is
 * opened in a new tab. Our own API route is not: a new tab sends no sign-in, so it would
 * only show a refusal.
 */
export async function downloadInvoicePdf(invoice: InvoicePdfSource): Promise<void> {
    try {
        const objectUrl = await fetchInvoicePdfObjectUrl(invoice);
        const a = document.createElement('a');
        a.href = objectUrl;
        a.download = buildInvoiceFilename(invoice);
        document.body.appendChild(a);
        a.click();
        document.body.removeChild(a);
        setTimeout(() => URL.revokeObjectURL(objectUrl), 1000);
    } catch (failure) {
        const address = invoicePdfNewTabUrl(invoice, failure);
        if (address) {
            window.open(address, '_blank', 'noopener,noreferrer');
        } else {
            toast.error('Could not download the invoice PDF.');
        }
    }
}

// ─── WhatsApp sharing ─────────────────────────────────────────────────────────

export interface InvoiceShareDetails {
    invoice: InvoicePdfSource;
    recipientName: string;
    /** Pre-formatted total, e.g. "₹8,260.00". */
    amountLabel: string;
    paymentLink?: string | null;
}

/** The message body shared alongside (or instead of) the PDF file. */
function buildShareMessage({
    invoice,
    recipientName,
    amountLabel,
    paymentLink,
    includePdfLink,
}: InvoiceShareDetails & { includePdfLink: boolean }): string {
    const lines = [
        `Hi ${recipientName}, your invoice ${invoiceNumberOf(invoice)} for ${amountLabel} is ready.`,
    ];
    if (paymentLink) lines.push(`Pay here: ${paymentLink}`);
    // Only append the PDF link when the file itself isn't being attached — otherwise the
    // recipient gets the document twice (once as a file, once as a link).
    if (includePdfLink) {
        const pdf = invoice.pdf_url || invoice.pdfUrl;
        if (pdf) lines.push(`Invoice PDF: ${pdf}`);
    }
    return lines.join('\n');
}

/**
 * Share an invoice to WhatsApp, attaching the actual PDF **file** when the browser
 * supports it.
 *
 * IMPORTANT CONSTRAINT: a `wa.me?text=` deep link can only carry text — WhatsApp's URL
 * scheme has no parameter for attaching a file. The only web mechanism that can hand a
 * real file to WhatsApp is the Web Share API (`navigator.share({ files })`), which is
 * available on mobile browsers and some desktop ones. So:
 *
 *  - Web Share API with file support → shares the real PDF + message (user picks WhatsApp).
 *  - Otherwise → opens WhatsApp with a message containing the payment link *and* a direct
 *    PDF link, which is the closest achievable behaviour.
 *
 * Returns which path was taken so the caller can tailor its toast.
 */
export async function shareInvoiceOnWhatsApp(
    details: InvoiceShareDetails
): Promise<'file' | 'link'> {
    // Try to attach the real PDF via the Web Share API.
    try {
        if (typeof navigator !== 'undefined' && typeof navigator.share === 'function') {
            const blob = await fetchInvoicePdf(details.invoice);
            const file = new File([blob], buildInvoiceFilename(details.invoice), {
                type: 'application/pdf',
            });
            // canShare({files}) is the only reliable capability probe; calling share()
            // with unsupported files throws on some browsers.
            if (navigator.canShare?.({ files: [file] })) {
                await navigator.share({
                    files: [file],
                    text: buildShareMessage({ ...details, includePdfLink: false }),
                });
                return 'file';
            }
        }
    } catch (err) {
        // AbortError = the user dismissed the share sheet; that's a deliberate cancel,
        // so don't silently fall back to opening WhatsApp behind their back.
        if (err instanceof DOMException && err.name === 'AbortError') return 'file';
        // Anything else (CORS, unsupported) → fall through to the link-based path.
    }

    const text = encodeURIComponent(buildShareMessage({ ...details, includePdfLink: true }));
    window.open(`https://wa.me/?text=${text}`, '_blank', 'noopener,noreferrer');
    return 'link';
}

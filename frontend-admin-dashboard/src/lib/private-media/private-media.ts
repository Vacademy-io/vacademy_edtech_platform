/**
 * Raw links to the private media bucket stored in older records (form file fields, AI chat
 * images, doubt images, support attachments, call recordings). The bucket no longer serves
 * anonymous reads, so such a link is exchanged for a short-lived signed link from
 * media-service before it is shown. Every other URL passes through unchanged.
 */

const PRIVATE_BUCKET = 'vacademy-media-storage';
const VIRTUAL_HOST = /^vacademy-media-storage\.s3(?:[.-][a-z0-9.-]+)?\.amazonaws\.com$/i;
const PATH_STYLE_HOST = /^s3(?:[.-][a-z0-9-]+)?\.amazonaws\.com$/i;

/** True for an unsigned link to the private bucket. Presigned links are left alone. */
export function isPrivateMediaUrl(value: unknown): value is string {
    if (typeof value !== 'string') return false;
    const v = value.trim();
    if (!/^https?:\/\//i.test(v)) return false;
    let u: URL;
    try {
        u = new URL(v);
    } catch {
        return false;
    }
    if (u.searchParams.has('X-Amz-Signature') || u.searchParams.has('Signature')) return false;
    if (VIRTUAL_HOST.test(u.hostname)) return u.pathname.length > 1;
    if (PATH_STYLE_HOST.test(u.hostname)) return u.pathname.startsWith(`/${PRIVATE_BUCKET}/`);
    return false;
}

/** Every distinct private-bucket link in a piece of HTML (src / href attribute values). */
export function privateMediaUrlsInHtml(html: string | null | undefined): string[] {
    if (!html || !html.includes(PRIVATE_BUCKET)) return [];
    const found = new Set<string>();
    const attr = /\b(?:src|href|poster)\s*=\s*(?:"([^"]*)"|'([^']*)')/gi;
    let m: RegExpExecArray | null;
    while ((m = attr.exec(html)) !== null) {
        const raw = (m[1] ?? m[2] ?? '').replace(/&amp;/g, '&');
        if (isPrivateMediaUrl(raw)) found.add(raw);
    }
    return [...found];
}

/** Replaces private-bucket links in src / href attributes with their signed links. */
export function replacePrivateMediaUrlsInHtml(
    html: string,
    signed: Record<string, string>
): string {
    if (!html) return html;
    return html.replace(
        /\b(src|href|poster)(\s*=\s*)("([^"]*)"|'([^']*)')/gi,
        (whole, name: string, eq: string, _q: string, dq?: string, sq?: string) => {
            const raw = (dq ?? sq ?? '').replace(/&amp;/g, '&');
            const to = signed[raw];
            if (!to || to === raw) return whole;
            return `${name}${eq}"${to.replace(/&/g, '&amp;').replace(/"/g, '&quot;')}"`;
        }
    );
}

export interface PrivateMediaSignItem {
    url: string;
    status: string;
    signed_url?: string | null;
    expires_at?: number | null;
}

export type PrivateMediaSignPost = (urls: string[]) => Promise<PrivateMediaSignItem[]>;

interface Waiter {
    resolve: (url: string) => void;
}

/**
 * Collects the links asked for within a short window into one request (at most `batchSize`
 * per request), and keeps signed links until shortly before they expire. Resolves to the
 * signed link, or to the original link when it could not be signed (the view then behaves
 * as it did before).
 */
export function createPrivateMediaSigner(
    post: PrivateMediaSignPost,
    opts: { batchSize?: number; delayMs?: number; now?: () => number; marginMs?: number } = {}
) {
    const batchSize = opts.batchSize ?? 50;
    const delayMs = opts.delayMs ?? 15;
    const now = opts.now ?? (() => Date.now());
    const marginMs = opts.marginMs ?? 5 * 60_000;
    const cache = new Map<string, { url: string; expiresAt: number }>();
    let queue = new Map<string, Waiter[]>();
    let timer: ReturnType<typeof setTimeout> | null = null;

    const flush = async () => {
        timer = null;
        const batch = queue;
        queue = new Map();
        const urls = [...batch.keys()];
        for (let i = 0; i < urls.length; i += batchSize) {
            const chunk = urls.slice(i, i + batchSize);
            let items: PrivateMediaSignItem[] = [];
            try {
                items = (await post(chunk)) ?? [];
            } catch {
                items = [];
            }
            chunk.forEach((url, idx) => {
                const item = items[idx];
                let result = url;
                if (item && item.url === url && item.status === 'SIGNED' && item.signed_url) {
                    result = item.signed_url;
                    const expiresAt =
                        typeof item.expires_at === 'number' ? item.expires_at : now() + 30 * 60_000;
                    cache.set(url, { url: result, expiresAt });
                }
                (batch.get(url) ?? []).forEach((w) => w.resolve(result));
            });
        }
    };

    const sign = (url: string): Promise<string> => {
        if (!isPrivateMediaUrl(url)) return Promise.resolve(url);
        const hit = cache.get(url);
        if (hit && hit.expiresAt - marginMs > now()) return Promise.resolve(hit.url);
        return new Promise<string>((resolve) => {
            const waiters = queue.get(url);
            if (waiters) waiters.push({ resolve });
            else queue.set(url, [{ resolve }]);
            if (!timer) timer = setTimeout(() => void flush(), delayMs);
        });
    };

    return { sign };
}

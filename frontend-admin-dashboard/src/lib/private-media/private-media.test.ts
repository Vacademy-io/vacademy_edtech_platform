import { describe, expect, it, vi } from 'vitest';
import {
    createPrivateMediaSigner,
    isPrivateMediaUrl,
    privateMediaUrlsInHtml,
    replacePrivateMediaUrlsInHtml,
    type PrivateMediaSignItem,
} from './private-media';

const RAW = 'https://vacademy-media-storage.s3.amazonaws.com/CUSTOM_FIELD/PUBLIC_UPLOAD/a%20b.png';
const RAW_REGION =
    'https://vacademy-media-storage.s3.ap-south-1.amazonaws.com/DOUBT_RESOLUTION/IMAGES/x.jpg';

describe('isPrivateMediaUrl', () => {
    it('matches unsigned links to the private bucket only', () => {
        expect(isPrivateMediaUrl(RAW)).toBe(true);
        expect(isPrivateMediaUrl(RAW_REGION)).toBe(true);
        expect(
            isPrivateMediaUrl('https://s3.ap-south-1.amazonaws.com/vacademy-media-storage/k/x.png')
        ).toBe(true);
        expect(isPrivateMediaUrl(`${RAW}?X-Amz-Signature=abc`)).toBe(false);
        expect(
            isPrivateMediaUrl('https://vacademy-media-storage-public.s3.amazonaws.com/k/x.png')
        ).toBe(false);
        expect(isPrivateMediaUrl('https://d1.cloudfront.net/k/x.png')).toBe(false);
        expect(isPrivateMediaUrl('https://vacademy-media-storage.s3.amazonaws.com/')).toBe(false);
        expect(isPrivateMediaUrl('not a url')).toBe(false);
        expect(isPrivateMediaUrl(undefined)).toBe(false);
    });
});

describe('HTML links', () => {
    const html = `<p>q</p><img src="${RAW}"><a href='${RAW_REGION}'>f</a><img src="https://cdn.example/x.png">`;

    it('finds private links in src and href', () => {
        expect(privateMediaUrlsInHtml(html)).toEqual([RAW, RAW_REGION]);
        expect(privateMediaUrlsInHtml('<p>none</p>')).toEqual([]);
    });

    it('replaces them with escaped signed links and leaves others', () => {
        const out = replacePrivateMediaUrlsInHtml(html, {
            [RAW]: 'https://signed.example/a?x=1&y="2"',
        });
        expect(out).toContain('src="https://signed.example/a?x=1&amp;y=&quot;2&quot;"');
        expect(out).toContain(`href='${RAW_REGION}'`);
        expect(out).toContain('src="https://cdn.example/x.png"');
    });
});

describe('createPrivateMediaSigner', () => {
    const signedItem = (url: string): PrivateMediaSignItem => ({
        url,
        status: 'SIGNED',
        signed_url: `${url}?sig=1`,
        expires_at: Date.now() + 60 * 60_000,
    });

    it('batches requests, caches results and passes other links through', async () => {
        const post = vi.fn(async (urls: string[]) => urls.map(signedItem));
        const signer = createPrivateMediaSigner(post, { delayMs: 1 });
        const [a, b, c] = await Promise.all([
            signer.sign(RAW),
            signer.sign(RAW_REGION),
            signer.sign(RAW),
        ]);
        expect(a).toBe(`${RAW}?sig=1`);
        expect(b).toBe(`${RAW_REGION}?sig=1`);
        expect(c).toBe(a);
        expect(post).toHaveBeenCalledTimes(1);
        expect(post.mock.calls[0]![0]).toEqual([RAW, RAW_REGION]);

        expect(await signer.sign(RAW)).toBe(a);
        expect(post).toHaveBeenCalledTimes(1);
        expect(await signer.sign('https://cdn.example/x.png')).toBe('https://cdn.example/x.png');
    });

    it('falls back to the original link when refused or on error', async () => {
        const refused = createPrivateMediaSigner(
            async (urls) => urls.map((url) => ({ url, status: 'REFUSED' })),
            { delayMs: 1 }
        );
        expect(await refused.sign(RAW)).toBe(RAW);
        const failing = createPrivateMediaSigner(
            async () => {
                throw new Error('down');
            },
            { delayMs: 1 }
        );
        expect(await failing.sign(RAW)).toBe(RAW);
    });

    it('splits large batches', async () => {
        const post = vi.fn(async (urls: string[]) => urls.map(signedItem));
        const signer = createPrivateMediaSigner(post, { delayMs: 1, batchSize: 2 });
        const urls = [1, 2, 3].map(
            (i) => `https://vacademy-media-storage.s3.amazonaws.com/k/${i}.png`
        );
        await Promise.all(urls.map((u) => signer.sign(u)));
        expect(post).toHaveBeenCalledTimes(2);
    });
});

import {
    forwardRef,
    type AnchorHTMLAttributes,
    type AudioHTMLAttributes,
    type ImgHTMLAttributes,
    type VideoHTMLAttributes,
} from 'react';
import { useQuery } from '@tanstack/react-query';
import {
    isPrivateMediaUrl,
    privateMediaUrlsInHtml,
    replacePrivateMediaUrlsInHtml,
    signPrivateMediaUrl,
} from '@/lib/private-media';

/** Signed links live 60 minutes; refetch well before that. */
const STALE_MS = 40 * 60_000;

/**
 * The link to show for a stored media URL: a raw private-bucket link becomes a short-lived
 * signed link (undefined while it is being fetched); any other URL is returned as is.
 */
export function useSignedMediaUrl(url: string | null | undefined): {
    url: string | undefined;
    isLoading: boolean;
} {
    const raw = typeof url === 'string' ? url.trim() : '';
    const isPrivate = isPrivateMediaUrl(raw);
    const query = useQuery({
        queryKey: ['private-media-url', raw],
        queryFn: () => signPrivateMediaUrl(raw),
        enabled: isPrivate,
        staleTime: STALE_MS,
        gcTime: STALE_MS + 10 * 60_000,
        retry: false,
    });
    if (!raw) return { url: undefined, isLoading: false };
    if (!isPrivate) return { url: raw, isLoading: false };
    return { url: query.data, isLoading: query.isLoading };
}

/**
 * HTML with its private-bucket links (img src, a href, ...) replaced by signed links. Returns
 * the HTML unchanged when it has none, and while the links are being fetched.
 */
export function usePrivateMediaHtml(html: string | null | undefined): string {
    const source = html ?? '';
    const urls = privateMediaUrlsInHtml(source);
    const query = useQuery({
        queryKey: ['private-media-html', urls],
        queryFn: async () => {
            const signed = await Promise.all(urls.map((u) => signPrivateMediaUrl(u)));
            return Object.fromEntries(urls.map((u, i) => [u, signed[i] ?? u])) as Record<
                string,
                string
            >;
        },
        enabled: urls.length > 0,
        staleTime: STALE_MS,
        gcTime: STALE_MS + 10 * 60_000,
        retry: false,
    });
    if (urls.length === 0 || !query.data) return source;
    return replacePrivateMediaUrlsInHtml(source, query.data);
}

type ImgProps = Omit<ImgHTMLAttributes<HTMLImageElement>, 'src'> & { src?: string | null };

/** An <img> whose private-bucket source is swapped for a signed link. */
export const PrivateMediaImage = forwardRef<HTMLImageElement, ImgProps>(function PrivateMediaImage(
    { src, ...rest },
    ref
) {
    const { url } = useSignedMediaUrl(src);
    if (!url) return null;
    return <img ref={ref} src={url} {...rest} />;
});

type LinkProps = Omit<AnchorHTMLAttributes<HTMLAnchorElement>, 'href'> & { href?: string | null };

/** An <a> whose private-bucket target is swapped for a signed link. */
export const PrivateMediaLink = forwardRef<HTMLAnchorElement, LinkProps>(function PrivateMediaLink(
    { href, children, ...rest },
    ref
) {
    const { url, isLoading } = useSignedMediaUrl(href);
    return (
        <a ref={ref} href={url} aria-busy={isLoading || undefined} {...rest}>
            {children}
        </a>
    );
});

type VideoProps = Omit<VideoHTMLAttributes<HTMLVideoElement>, 'src'> & { src?: string | null };

export const PrivateMediaVideo = forwardRef<HTMLVideoElement, VideoProps>(
    function PrivateMediaVideo({ src, ...rest }, ref) {
        const { url } = useSignedMediaUrl(src);
        if (!url) return null;
        return <video ref={ref} src={url} {...rest} />;
    }
);

type AudioProps = Omit<AudioHTMLAttributes<HTMLAudioElement>, 'src'> & { src?: string | null };

export const PrivateMediaAudio = forwardRef<HTMLAudioElement, AudioProps>(
    function PrivateMediaAudio({ src, ...rest }, ref) {
        const { url } = useSignedMediaUrl(src);
        if (!url) return null;
        return <audio ref={ref} src={url} {...rest} />;
    }
);

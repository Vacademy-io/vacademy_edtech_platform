/**
 * The first screen's ready copy: what one host's home page needs, kept in Cloudflare KV so
 * a visitor never waits for the backend and the font service to answer. Pure: the edge
 * (functions/_middleware.ts) does the reading, writing and timing.
 *
 * It holds the ingredients, not the finished markup, so a deploy that changes the markup
 * takes effect at once. Raise VERSION when FirstScreenSource or FontFaces changes shape.
 */
import type { FirstScreenSource, FontFaces } from "./catalogue-first-screen";

const VERSION = 1;
/** Written again after this even when nothing changed, so a copy in use never expires. */
const REWRITE_AFTER_MS = 24 * 60 * 60 * 1000;
/** A site nobody has opened for this long starts over rather than show a very old page. */
export const COPY_LIFETIME_SECONDS = 7 * 24 * 60 * 60;

export interface FirstScreenParts {
    source: FirstScreenSource;
    fonts: FontFaces;
}

export interface FirstScreenCopy extends FirstScreenParts {
    version: number;
    savedAt: number;
}

export const copyKey = (hostname: string): string => `first-screen:${hostname.toLowerCase()}`;

export const toCopy = ({ source, fonts }: FirstScreenParts, now: number): FirstScreenCopy => ({
    version: VERSION,
    savedAt: now,
    source,
    fonts,
});

/** The stored value, or null when it is missing, from another version, or not whole. */
export const readCopy = (value: unknown): FirstScreenCopy | null => {
    const copy = value as Partial<FirstScreenCopy> | null | undefined;
    if (!copy || copy.version !== VERSION || typeof copy.savedAt !== "number") return null;
    if (!copy.source?.html || typeof copy.source.css !== "string") return null;
    if (typeof copy.fonts?.css !== "string" || !Array.isArray(copy.fonts.preload)) return null;
    return copy as FirstScreenCopy;
};

/** Is the fresh build worth a write? KV bills writes, and limits them to one a second per key. */
export const shouldReplace = (kept: FirstScreenCopy | null, fresh: FirstScreenParts, now: number): boolean => {
    if (!kept) return true;
    if (JSON.stringify(kept.source) !== JSON.stringify(fresh.source)) return true;
    // Google did not hand over the font files this time: the copy that has them is the better one.
    if (kept.fonts.embedded && !fresh.fonts.embedded) return false;
    if (!kept.fonts.embedded && fresh.fonts.embedded) return true;
    return now - kept.savedAt > REWRITE_AFTER_MS;
};

/**
 * Click to edit: the preview says what was clicked (a picture's address or
 * the clicked words, learner preview-bridge `previewClickHint`); the editor
 * selects the block and the property panel opens the field that holds that
 * value. The request is parked here because the panel for the newly
 * selected block mounts after the click arrives.
 */

export type PreviewClickHint = { image: string } | { text: string };
export type PropPath = (string | number)[];

const FRESH_MS = 3_000;

let pending: { componentId: string; hint: PreviewClickHint; at: number } | null = null;
const listeners = new Set<() => void>();

export const isPreviewClickHint = (value: unknown): value is PreviewClickHint => {
    if (!value || typeof value !== 'object') return false;
    const v = value as Record<string, unknown>;
    return (typeof v.image === 'string' && v.image.length > 0) || (typeof v.text === 'string' && v.text.length > 0);
};

export const requestFieldFocus = (componentId: string, hint: PreviewClickHint) => {
    pending = { componentId, hint, at: Date.now() };
    listeners.forEach((listener) => listener());
};

/** The parked request for this block, once; null when none or stale. */
export const takeFieldFocus = (componentId: string): PreviewClickHint | null => {
    if (!pending || pending.componentId !== componentId || Date.now() - pending.at > FRESH_MS) return null;
    const { hint } = pending;
    pending = null;
    return hint;
};

export const onFieldFocusRequest = (listener: () => void) => {
    listeners.add(listener);
    return () => {
        listeners.delete(listener);
    };
};

const norm = (s: string) => s.replace(/\s+/g, ' ').trim().toLowerCase();

/** Last path part of a URL without query, e.g. "hero.jpg"; renditions often add a suffix. */
const fileStem = (url: string) => {
    const last = url.split('?')[0]!.split('#')[0]!.split('/').pop() || '';
    return last.replace(/\.[a-z0-9]+$/i, '').toLowerCase();
};

const leaves = (value: unknown, path: PropPath, out: { path: PropPath; value: string }[]) => {
    if (typeof value === 'string') out.push({ path, value });
    else if (Array.isArray(value)) value.forEach((v, i) => leaves(v, [...path, i], out));
    else if (value && typeof value === 'object') {
        Object.entries(value).forEach(([k, v]) => leaves(v, [...path, k], out));
    }
    return out;
};

/**
 * The prop path holding what was clicked, or null. Text: an exact match
 * first, then the longest value the clicked words contain (a heading split
 * by a highlight span), then a value that contains the clicked words (a
 * line of a longer paragraph). Image: same address, else same file name.
 */
export const findPropPath = (props: unknown, hint: PreviewClickHint): PropPath | null => {
    const all = leaves(props, [], []);
    if ('image' in hint) {
        const exact = all.find((l) => l.value && l.value === hint.image);
        if (exact) return exact.path;
        const stem = fileStem(hint.image);
        if (stem.length < 4) return null;
        const byName = all.find((l) => /^https?:|^\//.test(l.value) && (fileStem(l.value) === stem || (fileStem(l.value).length >= 8 && stem.startsWith(fileStem(l.value)))));
        return byName?.path ?? null;
    }
    const clicked = norm(hint.text);
    if (!clicked) return null;
    const texts = all.filter((l) => l.value.trim() && !/^https?:/.test(l.value));
    const exact = texts.find((l) => norm(l.value) === clicked);
    if (exact) return exact.path;
    const inside = texts
        .filter((l) => norm(l.value).length >= 3 && clicked.includes(norm(l.value)))
        .sort((a, b) => b.value.length - a.value.length)[0];
    if (inside) return inside.path;
    const around = texts.filter((l) => clicked.length >= 3 && norm(l.value).includes(clicked));
    return around.length ? around.sort((a, b) => a.value.length - b.value.length)[0]!.path : null;
};

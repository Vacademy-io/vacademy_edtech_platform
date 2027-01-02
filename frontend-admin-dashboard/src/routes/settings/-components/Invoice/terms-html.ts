/** Tags the rich-text editor keeps as they are when it re-saves notes & terms. */
const RICH_EDITOR_TAGS = new Set([
    'p', 'br', 'strong', 'b', 'em', 'i', 'u', 's', 'ul', 'ol', 'li', 'a',
    'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'blockquote',
]);

/** Attributes the rich-text editor keeps on a link. */
const LINK_ATTRIBUTES = new Set(['href', 'target', 'rel']);

/**
 * True when stored notes & terms carry markup the rich-text editor would silently drop on its
 * next save: a class or style an invoice template styles (e.g. `<p class="strong">` printed in
 * bold), or a tag outside the editor's set (table, div, span, …). Such text is edited as HTML
 * instead, so editing one line never strips the formatting the PDF relies on.
 */
export const richEditorWouldDropMarkup = (html: string | null | undefined): boolean => {
    if (!html) return false;
    const openingTag = /<\s*([a-zA-Z][a-zA-Z0-9]*)([^>]*)>/g;
    let match: RegExpExecArray | null;
    while ((match = openingTag.exec(html)) !== null) {
        const tag = (match[1] ?? '').toLowerCase();
        const attributes = (match[2] ?? '').replace(/\/\s*$/, '').trim();
        if (!RICH_EDITOR_TAGS.has(tag)) return true;
        if (!attributes) continue;
        if (tag !== 'a') return true;
        const names = Array.from(attributes.matchAll(/([a-zA-Z_:][-a-zA-Z0-9_:.]*)\s*=/g)).map((m) =>
            (m[1] ?? '').toLowerCase()
        );
        if (names.some((name) => !LINK_ATTRIBUTES.has(name))) return true;
    }
    return false;
};

import DOMPurify from 'dompurify';

/**
 * Sanitiser for learning content (lesson documents, slides, questions, options,
 * explanations, passages, course descriptions) before it reaches
 * `dangerouslySetInnerHTML` or `innerHTML`.
 *
 * Learning content legitimately carries embeds from many hosts (forms, docs,
 * slides, simulations, audio and video players), images, audio/video, tables,
 * MathML and pre-rendered KaTeX, SVG, `<style>` blocks, inline styles, classes
 * and `data-*` attributes. All of that is kept so the content looks the same.
 *
 * Removed: scripts, event-handler attributes, `javascript:`/`vbscript:` URLs
 * (and other non-standard URL schemes), `srcdoc`, `<base>`, `<meta>`, and
 * `<iframe>`/`<object>`/`<embed>` without an http(s) or relative source URL.
 *
 * Iframes from any https host are kept, with their `allow`, `allowfullscreen`
 * and related attributes. No `sandbox` is added because it breaks embeds.
 *
 * `FORCE_BODY` keeps a leading `<style>` block (it would otherwise be parsed
 * into `<head>` and dropped). A dedicated instance keeps the hooks off the
 * global DOMPurify used elsewhere.
 */

const EMBED_TAGS = new Set(['IFRAME', 'OBJECT', 'EMBED']);

/** True for http(s) or relative URLs; false for javascript:, data:, blob: etc. */
export const isWebUrl = (value: string | null | undefined): boolean => {
    if (!value) return false;
    // Strip control characters and whitespace that browsers ignore in schemes.
    // eslint-disable-next-line no-control-regex
    const v = value.replace(/[\u0000-\u0020\u007f-\u009f]/g, '');
    const scheme = /^([a-z][a-z0-9+.-]*):/i.exec(v);
    if (!scheme) return true; // relative or protocol-relative
    const s = scheme[1]!.toLowerCase();
    return s === 'http' || s === 'https';
};

let purifier: typeof DOMPurify | null = null;

const getPurifier = () => {
    if (purifier) return purifier;
    const instance = DOMPurify(window);
    instance.addHook('afterSanitizeAttributes', (node) => {
        if (!(node instanceof Element)) return;
        if (node.hasAttribute('target')) node.setAttribute('rel', 'noopener noreferrer');
        if (EMBED_TAGS.has(node.tagName)) {
            node.removeAttribute('srcdoc');
            const src = node.getAttribute(node.tagName === 'OBJECT' ? 'data' : 'src');
            // A source dropped as unsafe leaves the element empty, so remove it too.
            if (!isWebUrl(src)) node.remove();
        }
    });
    purifier = instance;
    return instance;
};

export const sanitizeContentHtml = (html: string | null | undefined): string =>
    html
        ? (getPurifier().sanitize(html, {
              USE_PROFILES: { html: true, svg: true, svgFilters: true, mathMl: true },
              FORCE_BODY: true,
              // Rendered mermaid diagrams put their HTML labels inside <foreignObject>.
              HTML_INTEGRATION_POINTS: { 'annotation-xml': true, foreignobject: true },
              ADD_TAGS: ['iframe', 'object', 'embed', 'semantics', 'annotation', 'foreignObject'],
              ADD_ATTR: [
                  'target',
                  'allow',
                  'allowfullscreen',
                  'allowtransparency',
                  'webkitallowfullscreen',
                  'mozallowfullscreen',
                  'frameborder',
                  'scrolling',
                  'marginwidth',
                  'marginheight',
                  'referrerpolicy',
                  'sandbox',
                  'data',
                  'encoding',
              ],
              FORBID_TAGS: ['base', 'meta', 'script'],
              FORBID_ATTR: ['srcdoc'],
          }) as string)
        : '';

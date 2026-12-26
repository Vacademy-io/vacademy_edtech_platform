import DOMPurify from "dompurify";

/**
 * Sanitiser for staff-authored rich-text HTML (announcements, system alerts,
 * product-page text and HTML blocks, terms, success-page content) before it
 * reaches `dangerouslySetInnerHTML`.
 *
 * DOMPurify's defaults keep what the editors emit — headings, lists, tables,
 * links, images, audio/video, inline `style`, `class` and `data-*` — and drop
 * scripts, event-handler attributes and `javascript:` URLs.
 *
 * Adjustments:
 *  - `target` is kept so links still open in a new tab; any link with a
 *    `target` gets `rel="noopener noreferrer"`.
 *  - Embedded video players are kept: an `<iframe>` survives only when its
 *    `src` is https and on one of EMBED_HOSTS (or a vacademy.io host), with its
 *    `allow` / `allowfullscreen` / `frameborder` attributes. Any other iframe
 *    is removed.
 *
 * A dedicated instance keeps these hooks off the global DOMPurify used elsewhere.
 */

const EMBED_HOSTS = new Set([
  "youtube.com",
  "www.youtube.com",
  "youtube-nocookie.com",
  "www.youtube-nocookie.com",
  "player.vimeo.com",
]);

export const isAllowedEmbedSrc = (src: string | null | undefined): boolean => {
  if (!src) return false;
  let url: URL;
  try {
    url = new URL(src.trim());
  } catch {
    return false;
  }
  if (url.protocol !== "https:") return false;
  const host = url.hostname.toLowerCase();
  return EMBED_HOSTS.has(host) || host === "vacademy.io" || host.endsWith(".vacademy.io");
};

let purifier: typeof DOMPurify | null = null;

const getPurifier = () => {
  if (purifier) return purifier;
  const instance = DOMPurify(window);
  instance.addHook("afterSanitizeAttributes", (node) => {
    if (!(node instanceof Element)) return;
    if (node.hasAttribute("target")) node.setAttribute("rel", "noopener noreferrer");
    if (node.tagName === "IFRAME") {
      node.removeAttribute("srcdoc");
      if (!isAllowedEmbedSrc(node.getAttribute("src"))) node.remove();
    }
  });
  purifier = instance;
  return instance;
};

export const sanitizeRichHtml = (html: string | null | undefined): string =>
  html
    ? (getPurifier().sanitize(html, {
        ADD_TAGS: ["iframe"],
        ADD_ATTR: ["target", "allow", "allowfullscreen", "frameborder"],
      }) as string)
    : "";

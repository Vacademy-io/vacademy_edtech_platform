/**
 * The first screen of a catalogue home page, built from the site's own JSON so the
 * edge (functions/_middleware.ts) can put it into the HTML. Without it a phone shows
 * nothing until the app has downloaded, booted and fetched the site.
 *
 * It draws a header bar and the home page's first htmlBlock. The app removes nothing:
 * a few lines of inline script drop this copy as soon as the real block is on screen.
 *
 * Safety: this HTML runs in the top document, without DOMPurify (there is no DOM at the
 * edge). So it does not clean anything up - it accepts only markup that is entirely
 * inside a small allowlist and returns null for the rest, which serves the page as
 * before. Anything it cannot reproduce faithfully also returns null.
 */
import { scrubCss, wrapBareColourTokens } from "./catalogue-html";

const MAX_HTML = 30000; // the renderer truncates past this, so a longer block is not reproducible
const MAX_CSS = 20000;

const TAGS = new Set(
    (
        "a article aside b br button del div em figcaption figure footer h1 h2 h3 h4 h5 h6 header hr i img ins li mark nav ol p s " +
        "section small span strike strong sub sup time u ul"
    ).split(" ")
);
const ATTRS = new Set(
    (
        "class id style title role aria-label aria-hidden href target rel src alt width height loading datetime " +
        "data-vacademy data-route data-target data-href data-audience data-course data-media"
    ).split(" ")
);
const URL_ATTRS = new Set(["href", "src"]);

const TOKEN_RE =
    /<!--[\s\S]*?-->|<(\/?)([a-zA-Z][a-zA-Z0-9-]*)((?:\s+[^\s"'<>/=]+(?:\s*=\s*(?:"[^"]*"|'[^']*'|[^\s"'=<>`]+))?)*)\s*(\/?)>/g;
const ATTR_RE = /([^\s"'<>/=]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+)))?/g;

const escapeAttr = (v: string): string => v.replace(/"/g, "&quot;").replace(/</g, "&lt;");
const escapeText = (v: string): string =>
    v.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");

/** http(s), mailto, tel, or a same-site path. No entities (but &amp;), spaces or control characters. */
export const isSafeUrl = (value: string): boolean => {
    // eslint-disable-next-line no-control-regex
    if (/[\u0000-\u0020\\]/.test(value)) return false;
    if (/&(?!amp;)/i.test(value)) return false;
    if (value.startsWith("//")) return false;
    const scheme = /^([^/?#]*):/.exec(value)?.[1];
    return scheme === undefined || /^(https?|mailto|tel)$/i.test(scheme);
};

/** A 1x1 transparent GIF: what the copy's pictures point at until the app draws the real ones. */
const BLANK = "data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7";

/** The markup re-written tag by tag, or null if any of it is outside the allowlist. */
export const toStrictHtml = (html: string, { holdImages = false } = {}): string | null => {
    if (html.length > MAX_HTML || html.includes("{{")) return null;
    let out = "";
    let last = 0;
    TOKEN_RE.lastIndex = 0;
    let m: RegExpExecArray | null;
    while ((m = TOKEN_RE.exec(html))) {
        const text = html.slice(last, m.index);
        if (text.includes("<")) return null;
        out += text;
        last = m.index + m[0].length;
        if (m[2] === undefined) continue; // comment
        const [, closing, rawTag, rawAttrs = ""] = m;
        const tag = rawTag.toLowerCase();
        if (!TAGS.has(tag)) return null;
        if (closing) {
            out += `</${tag}>`;
            continue;
        }
        let attrs = "";
        for (const a of rawAttrs.matchAll(ATTR_RE)) {
            const name = a[1].toLowerCase();
            const value = a[2] ?? a[3] ?? a[4] ?? "";
            if (!ATTRS.has(name)) return null;
            if (URL_ATTRS.has(name) && !isSafeUrl(value)) return null;
            if (holdImages && tag === "img" && name === "src") {
                attrs += ` src="${BLANK}" data-held=""`;
                continue;
            }
            attrs += ` ${name}="${escapeAttr(name === "style" ? scrubCss(value) : value)}"`;
        }
        out += `<${tag}${attrs}>`;
    }
    const tail = html.slice(last);
    return tail.includes("<") ? null : out + tail;
};

/** Variables that exist before the app boots. Any other one the block does not define itself
 *  (theme colours above all) would paint wrong, so such a block is not pre-rendered. */
const BOOT_VARS = new Set(["--catalogue-body-font", "--catalogue-heading-font"]);

export const toStrictCss = (css: string): string | null => {
    if (css.length > MAX_CSS) return null;
    const own = new Set(Array.from(css.matchAll(/(--[\w-]+)\s*:/g), (m) => m[1]));
    for (const m of css.matchAll(/var\(\s*(--[\w-]+)/g)) {
        if (!own.has(m[1]) && !BOOT_VARS.has(m[1])) return null;
    }
    return scrubCss(wrapBareColourTokens(css));
};

/** "Inter, sans-serif" -> "Inter". Null for anything that is not a plain family name. */
const familyName = (value: unknown): string | null => {
    const first = String(value || "").split(",")[0].replace(/["']/g, "").trim();
    return /^[A-Za-z0-9 ]{1,40}$/.test(first) ? first : null;
};

const safeColour = (value: unknown): string | null => {
    const v = String(value || "").trim();
    return /^(#[0-9a-fA-F]{3,8}|rgba?\([0-9., %]+\))$/.test(v) ? v : null;
};

export interface FirstScreenSource {
    /** Header bar. */
    logo: string;
    title: string;
    background: string;
    /** The bar's own colour: a dark header paints the dark theme's surface over the site colour. */
    barBackground: string;
    foreground: string;
    /** A dark page's text colour; "" on a light page, which inherits the app's as before. */
    pageColor: string;
    /** The first htmlBlock, already strict. */
    html: string;
    css: string;
    bodyFont: string | null;
    headingFont: string | null;
    /** The block's visible text, to choose which font subsets to preload. */
    text: string;
}

/*
 * The keys that have been checked against the renderer. A header, home page or first block
 * carrying anything else is not pre-rendered: many of them change what is drawn
 * (showCondition, visibleWhen, style, hideSiteChrome, barSize, ...), and a key added
 * tomorrow should switch this off rather than make the copy disagree with the app.
 */
const HEADER_PROPS = new Set(["logo", "title", "navigation", "authLinks", "showSearch"]);
const PAGE_KEYS = new Set(["id", "route", "title", "seo", "components", "enabled", "published"]);
const BLOCK_KEYS = new Set(["id", "type", "props", "enabled"]);
const only = (value: unknown, allowed: Set<string>): boolean =>
    Object.keys((value as object) ?? {}).every((key) => allowed.has(key));

/* eslint-disable @typescript-eslint/no-explicit-any -- the catalogue JSON is untyped here */
/** What to draw for this catalogue's home page, or null when it cannot be reproduced. */
export const firstScreenSource = (catalogue: any): FirstScreenSource | null => {
    const global = catalogue?.globalSettings ?? {};
    // A translated site picks its language in the browser; the edge cannot know it.
    if (global.i18n) return null;
    // A shop adds a category row to the header and pages of its own.
    if (global.commerce) return null;
    // An intro screen or a mandatory lead form comes before the page. The app takes the
    // first "mandatory" anywhere in the JSON as the form's, so any true one counts.
    if (catalogue?.introPage?.enabled) return null;
    if (global.leadCollection?.enabled && /"mandatory"\s*:\s*true/.test(JSON.stringify(catalogue))) return null;

    const layout = global.layout ?? {};
    if (Object.keys(layout).some((k) => k !== "header" && k !== "footer")) return null;
    const header = layout.header;
    if (header?.type !== "header" || header.enabled === false || !only(header.props, HEADER_PROPS)) return null;

    const home = (catalogue?.pages ?? []).find(
        (p: any) => p?.id === "home" || ["", "home", "homepage"].includes(String(p?.route || "").replace(/^\//, "").toLowerCase())
    );
    if (!home || !only(home, PAGE_KEYS)) return null;
    // A page with a header block of its own is laid out differently.
    if (home.components?.some((c: any) => c?.type === "header")) return null;
    const block = home.components?.find((c: any) => c?.enabled !== false);
    if (block?.type !== "htmlBlock" || !only(block, BLOCK_KEYS)) return null;

    const rawHtml = String(block.props?.html || "");
    // The copy is on screen before the app's code has arrived. Its pictures would be fetched at
    // once (even "lazy" ones, on a slow connection) and push that download back by seconds, so
    // they are held: same box, blank, filled when the app draws the real block.
    const html = toStrictHtml(rawHtml, { holdImages: true });
    const css = toStrictCss(String(block.props?.css || ""));
    if (!html || css === null) return null;

    const darkPage = global.mode === "dark";
    const dark = darkPage || String(header.style?.customClass || "").split(/\s+/).includes("dark");
    const logo = String(header.props?.logo || "");
    const fonts = global.fonts?.enabled === false ? {} : (global.fonts ?? {});
    return {
        logo: /^https:\/\//i.test(logo) && isSafeUrl(logo) ? logo : "",
        title: String(header.props?.title || ""),
        background: safeColour(header.style?.backgroundColor) ?? (dark ? "#020817" : "#ffffff"),
        barBackground: dark ? "#020817" : (safeColour(header.style?.backgroundColor) ?? "#ffffff"),
        foreground: dark ? "#f8fafc" : "#0f172a",
        pageColor: darkPage ? "#f8fafc" : "",
        html,
        css: `${css}img[data-held]{visibility:hidden}`,
        bodyFont: familyName(fonts.family),
        headingFont: familyName(fonts.headingFamily),
        text: `${header.props?.title || ""} ${html.replace(/<[^>]*>/g, " ")}`,
    };
};
/* eslint-enable @typescript-eslint/no-explicit-any */

export const googleFontsCssUrl = (family: string, text = ""): string =>
    `https://fonts.googleapis.com/css2?family=${encodeURIComponent(family).replace(/%20/g, "+")}:wght@300;400;500;600;700&display=block` +
    (text ? `&text=${encodeURIComponent(text)}` : "");

/**
 * The distinct characters of the text, for a font cut down to just those, or "" when the
 * full font is the safer choice: scripts whose letters join or reorder (Arabic, the Indian
 * scripts, Thai…) need shapes that a list of characters does not name, and a long list
 * (Chinese, Japanese, Korean) is no saving.
 */
export const lettersOf = (text: string): string => {
    const letters = [...new Set(text.replace(/\s+/g, " "))].sort();
    if (letters.length > 200 || letters.some((c) => /[\u0590-\u109f\u1780-\u17ff]/.test(c))) return "";
    return letters.join("");
};

const inRange = (range: string, codePoints: number[]): boolean =>
    range.split(",").some((part) => {
        const [from, to] = part.trim().replace(/^U\+/i, "").split("-");
        const lo = parseInt(from, 16);
        const hi = parseInt(to ?? from, 16);
        return codePoints.some((c) => c >= lo && c <= hi);
    });

export interface FontFaces {
    css: string;
    preload: string[];
    /** The fonts are inside `css`, so the copy can be painted without any other file. */
    embedded?: boolean;
}

/** Past this the fonts would hold the page up more than they help it. */
const EMBED_LIMIT_BYTES = 48 * 1024;

const toBase64 = (bytes: Uint8Array): string => {
    let binary = "";
    for (let i = 0; i < bytes.length; i += 8192) binary += String.fromCharCode(...bytes.subarray(i, i + 8192));
    return btoa(binary);
};

/**
 * Google lists a variable font once per weight, with one file behind all of them. As one
 * rule with a weight range, that file is written into the page once instead of five times.
 */
const mergeWeights = (css: string): string => {
    const WEIGHT = /font-weight:\s*(\d+)\s*;/;
    const groups = new Map<string, number[]>();
    for (const [face] of css.matchAll(/@font-face\s*\{[^}]*\}/g)) {
        const weight = WEIGHT.exec(face)?.[1];
        const key = weight ? face.replace(WEIGHT, "font-weight: *;") : face;
        groups.set(key, [...(groups.get(key) ?? []), ...(weight ? [Number(weight)] : [])]);
    }
    return [...groups]
        .map(([face, weights]) => {
            const lo = Math.min(...weights);
            const hi = Math.max(...weights);
            return weights.length ? face.replace("font-weight: *;", `font-weight: ${lo === hi ? lo : `${lo} ${hi}`};`) : face;
        })
        .join("");
};

/** Puts the font files into the rules. null when one cannot be read or they are too large. */
export const embedFonts = async (
    css: string,
    load: (url: string) => Promise<Uint8Array | null>,
): Promise<FontFaces | null> => {
    const urls = [...new Set([...css.matchAll(/url\((https:\/\/fonts\.gstatic\.com\/[^)\s"']+)\)/g)].map((m) => m[1]))];
    if (!urls.length || urls.length > 4) return null;
    const files = await Promise.all(urls.map(load));
    if (files.some((file) => !file?.length)) return null;
    if (files.reduce((sum, file) => sum + file!.length, 0) > EMBED_LIMIT_BYTES) return null;
    let out = mergeWeights(css);
    urls.forEach((url, i) => {
        out = out.split(`url(${url})`).join(`url(data:font/woff2;base64,${toBase64(files[i]!)})`);
    });
    return { css: out, preload: [], embedded: true };
};

const PRELOAD_SHARE = 0.2;

/**
 * The @font-face rules (from a Google Fonts stylesheet) that this text needs. The first
 * paint has to use the real font: text painted in a fallback face is smaller, so the
 * app's later copy would count as a new, late "largest contentful paint".
 */
export const pickFontFaces = (stylesheet: string, text: string): FontFaces => {
    const codePoints = [...text].map((c) => c.codePointAt(0)!).filter((c) => c > 32);
    const files = new Set<string>();
    let css = "";
    for (const [face] of stylesheet.matchAll(/@font-face\s*\{[^}]*\}/g)) {
        const url = /src:\s*url\((https:\/\/fonts\.gstatic\.com\/[^)\s"']+)\)/.exec(face)?.[1];
        const range = /unicode-range:\s*([^;}]+)/.exec(face)?.[1];
        if (!url || !range || face.includes("<")) continue;
        const used = codePoints.filter((c) => inRange(range, [c])).length;
        if (!used) continue;
        css += face;
        // Preload only a file that draws a real share of the text. One ₹ sign is not worth
        // holding up the app for; its subset still loads, just without the head start.
        if (used >= codePoints.length * PRELOAD_SHARE) files.add(url);
    }
    return { css, preload: [...files] };
};

/**
 * Runs right after the copy is parsed. Drops it at once for a signed-in visitor (the app
 * sends them elsewhere) or a browser without declarative shadow DOM; otherwise when the
 * app has drawn the real block (and its stylesheet is in, see unblockPaint), when the route
 * changes, or after 10 s whatever happens.
 */
const REMOVE_SCRIPT = `(function(){var o=document.getElementById('vac-first-screen'),t;if(!o)return;function bye(){clearInterval(t);if(o){o.remove();o=null}}var s=null;try{s=localStorage.getItem('accessToken')||localStorage.getItem('CapacitorStorage.accessToken')}catch(e){}if(s||!('shadowRootMode' in HTMLTemplateElement.prototype)||/accessToken|refreshToken/.test(location.hash))return bye();var p=location.pathname,n=0;t=setInterval(function(){var h=document.querySelector('#root .catalogue-html-section');if(location.pathname!==p||++n>100)bye();else if(h&&h.shadowRoot&&h.shadowRoot.childElementCount>1&&!document.documentElement.hasAttribute('data-vac-css')){clearInterval(t);requestAnimationFrame(function(){requestAnimationFrame(bye)})}},100)})();`;

/**
 * For a copy with its fonts inside. Even those are ready a frame or two late, and the text
 * would be laid out twice; so the copy is shown once, when they are (or after a second,
 * whatever happens). The title waits for the logo, which would push it aside.
 */
const REVEAL_SCRIPT = `(function(){var o=document.getElementById('vac-first-screen');if(!o)return;var i=o.querySelector('.vac-fs-bar img'),s=o.querySelector('.vac-fs-bar span');if(i&&!i.complete){s.style.visibility='hidden';i.onload=i.onerror=function(){s.style.visibility=''}}function show(){if(o){o.style.visibility='';o=null}}if(!document.fonts||!window.Promise)return;var f=[];document.fonts.forEach(function(x){f.push(x.load())});o.style.visibility='hidden';Promise.all(f).then(show,show);setTimeout(show,1000)})();`;

export interface FirstScreen {
    head: string;
    body: string;
    /** The copy needs no other file, so nothing else may hold up the first paint. */
    selfContained?: boolean;
}

/** The two strings to put into index.html. */
export const renderFirstScreen = (source: FirstScreenSource, fonts: FontFaces): FirstScreen => {
    const fontVar = (name: string, family: string | null, fallback: string) =>
        family ? `${name}:'${family}',${fallback};` : "";
    const head =
        fonts.preload
            .map((url) => `<link rel="preload" as="font" type="font/woff2" crossorigin href="${escapeAttr(url)}">`)
            .join("") +
        `<style id="vac-first-screen-css">${fonts.css}` +
        `#vac-first-screen{position:absolute;top:0;left:0;right:0;min-height:100vh;overflow:hidden;z-index:2147483000;background:${source.background};line-height:1.5;` +
        (source.pageColor ? `color:${source.pageColor};` : "") +
        fontVar("--catalogue-body-font", source.bodyFont, "sans-serif") +
        fontVar("--catalogue-heading-font", source.headingFont, "serif") +
        `font-family:var(--catalogue-body-font,system-ui),system-ui,sans-serif}` +
        `#vac-first-screen .vac-fs-bar{box-sizing:border-box;display:flex;align-items:center;gap:12px;height:64px;padding:0 16px;background:${source.barBackground};color:${source.foreground};border-bottom:1px solid rgba(127,127,127,.2)}` +
        `#vac-first-screen .vac-fs-bar img{height:48px;width:auto;max-width:160px;object-fit:contain}` +
        `#vac-first-screen .vac-fs-bar span{font-size:16px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}` +
        `@media (min-width:768px){#vac-first-screen .vac-fs-bar{height:80px}#vac-first-screen .vac-fs-bar img{height:64px}#vac-first-screen .vac-fs-bar span{font-size:18px}}` +
        `</style>`;
    const body =
        `<div id="vac-first-screen"><div class="vac-fs-bar">` +
        (source.logo ? `<img src="${escapeAttr(source.logo)}" alt="">` : "") +
        `<span>${escapeText(source.title)}</span></div>` +
        `<div><template shadowrootmode="open"><style>:host{display:block;font-family:inherit;color:inherit;}${source.css}</style>${source.html}</template></div>` +
        `</div><script>${fonts.embedded ? REVEAL_SCRIPT : ""}${REMOVE_SCRIPT}</script>`;
    return { head, body, ...(fonts.embedded ? { selfContained: true } : {}) };
};

/**
 * Lets the copy paint before the app's stylesheets and jQuery have arrived; on a phone they
 * held it back by seconds. They still load at once and at full priority, jQuery still runs
 * before the app (both wait for the end of the document, in order), and the app itself stays
 * hidden until its own stylesheet is in, so it is never seen unstyled.
 */
const unblockPaint = (head: string): string => {
    const STYLESHEET = /<link\b[^>]*\brel="stylesheet"[^>]*>/g;
    const isApp = (tag: string) => /\bhref="\/assets\//.test(tag);
    if ((head.match(STYLESHEET) ?? []).filter(isApp).length !== 1) return head;
    const shown = "document.documentElement.removeAttribute('data-vac-css')";
    const out = head
        .replace(STYLESHEET, (tag) => {
            // The tag becomes a stylesheet once its file is here, then fires "load" again.
            const ready = isApp(tag) ? `else{${shown}}` : "";
            const failed = isApp(tag) ? ` onerror="this.rel==='preload'?this.rel='stylesheet':${shown}"` : "";
            return tag.replace(
                'rel="stylesheet"',
                `rel="preload" as="style" onload="if(this.rel==='preload'){this.rel='stylesheet'}${ready}"${failed}`,
            );
        })
        .replace(/<script src="\/vendor\/jquery\.min\.js">/, '<script defer src="/vendor/jquery.min.js">');
    return (
        `${out}<style>html[data-vac-css] #root{visibility:hidden}</style>` +
        `<script>document.documentElement.setAttribute('data-vac-css','');setTimeout(function(){${shown}},10000)</script>`
    );
};

/** Puts the two strings into the document; returns it unchanged if either anchor is missing. */
export const injectFirstScreen = (html: string, screen: FirstScreen): string => {
    if (!html.includes("</head>") || !/<body[^>]*>/.test(html)) return html;
    const end = html.indexOf("</head>");
    const document = screen.selfContained ? unblockPaint(html.slice(0, end)) + html.slice(end) : html;
    // Function replacements: the block's own text may contain "$&" and friends.
    return document
        .replace("</head>", () => `${screen.head}</head>`)
        .replace(/<body[^>]*>/, (tag) => `${tag}${screen.body}`);
};

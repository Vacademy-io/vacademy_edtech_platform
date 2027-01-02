/**
 * Printed pages: a builder page saved as the browser finally shows it, sent as plain HTML.
 *
 * A builder page is drawn by the app, so a phone shows nothing until about 2 MB of script has
 * arrived, and a crawler that runs no script reads an empty page. A printed page is readable at
 * once, by both. The app is loaded when the visitor starts to use the page (or a while after it
 * has loaded), draws the same page out of sight, and takes over: what was typed, opened or
 * tapped meanwhile is carried across.
 *
 * TRIAL: only the addresses listed below, from files printed by hand. Any other address is
 * never affected, and without its file a listed one is answered by the app as before.
 *
 * No imports: used by the edge (functions/_middleware.ts) and by the app.
 */
export interface PrintedPage {
  title: string;
  /** Meta, canonical and structured-data tags, as HTML. */
  head: string;
  /** class and style of <html>: the colours and fonts the page is drawn with. */
  htmlClass: string;
  htmlStyle: string;
  /** Only the rules the page uses, fonts included. */
  css: string;
  /** Font files needed for the first paint. */
  fonts: string[];
  /** The page. HTML sections are declarative shadow roots; it carries no script. */
  body: string;
}

export interface PrintedSite {
  /** Where the site is mounted, without a slash at the end. */
  base: string;
  /** Folder with one <page>.json per page; "homepage" is the site's first page. */
  files: string;
}

export const PRINTED_SITES: Readonly<Record<string, PrintedSite>> = {
  "student.elevateeducation.in": {
    base: "/elevate-v3",
    files: "https://site-prints.pages.dev/elevate-v3/",
  },
};

/** On <html> from the first byte until the app has taken over. */
export const PRINT_ATTR = "data-vac-print";

/** True while the app draws a page the visitor is already reading: entry animations are skipped. */
export const isTakingOverPrint = (): boolean =>
  typeof document !== "undefined" && document.documentElement.hasAttribute(PRINT_ATTR);

/** Ad and analytics parameters do not change what a page shows. Anything else might. */
const HARMLESS_PARAM = /^(utm_[a-z_]+|fbclid|gclid|gbraid|wbraid|msclkid)$/i;

/** The file for this address, or null when the app should answer. */
export function printedPageUrl(
  url: { hostname: string; pathname: string; searchParams: URLSearchParams },
  sites: Readonly<Record<string, PrintedSite>> = PRINTED_SITES
): string | null {
  const host = url.hostname.toLowerCase();
  const site = Object.prototype.hasOwnProperty.call(sites, host) ? sites[host] : undefined;
  if (!site) return null;
  if (![...url.searchParams.keys()].every((key) => HARMLESS_PARAM.test(key))) return null;
  const path = url.pathname.replace(/\/+$/, "");
  if (path === site.base) return `${site.files}homepage.json`;
  if (!path.startsWith(`${site.base}/`)) return null;
  const page = path.slice(site.base.length + 1);
  return /^[a-z0-9][a-z0-9-]*$/.test(page) ? `${site.files}${page}.json` : null;
}

export function readPrint(value: unknown): PrintedPage | null {
  const p = value as Partial<PrintedPage> | null;
  const text = [p?.title, p?.head, p?.htmlClass, p?.htmlStyle, p?.css, p?.body];
  if (!text.every((v) => typeof v === "string") || !p!.body || !Array.isArray(p!.fonts)) return null;
  // The page itself never carries script; one that does was not printed by us.
  return /<script\b/i.test(p!.body!) || /<\/style/i.test(p!.css!) ? null : (p as PrintedPage);
}

/** After the page has loaded and nobody has touched it. */
const IDLE_START_MS = 8000;

/**
 * Runs in the page, right after the copy. Plain old JavaScript: it is sent as it is.
 * `B` is what the app needs, in order: stylesheets, then scripts.
 */
function handOver(B: { css: string[]; js: { src: string; module: boolean }[] }, attr: string, idleMs: number) {
  const D = document;
  const H = D.documentElement;
  const copy = D.getElementById("vac-print");
  const root = D.getElementById("root");
  let started = false;
  let waiting = B.css.length;
  let lastKey = 0;
  let tapped: { at: number; text: string } | null = null;
  if (!copy || !root) return;

  const USABLE = "a,button,summary,input,select,textarea,label,[role=button],[role=combobox],[data-vacademy]";
  // Everything that can be tapped, in page order, inside the HTML sections too.
  const usable = (from: ParentNode): HTMLElement[] => {
    const out: HTMLElement[] = [];
    from.querySelectorAll<HTMLElement>("*").forEach((el) => {
      if (el.matches(USABLE)) out.push(el);
      if (el.shadowRoot) out.push(...usable(el.shadowRoot));
    });
    return out;
  };
  const words = (el: Element) => (el.textContent || "").replace(/\s+/g, " ").trim();
  const focused = (): Element | null => {
    let el = D.activeElement;
    while (el?.shadowRoot?.activeElement) el = el.shadowRoot.activeElement;
    return el;
  };

  // The line of text at the top of the screen: the app's page may be a little taller or shorter
  // above it (its effects add room), and the visitor's place in the text must not move.
  const lines = (from: ParentNode): HTMLElement[] => {
    const out: HTMLElement[] = [];
    from.querySelectorAll<HTMLElement>("*").forEach((el) => {
      if (/^(H[1-6]|P|LI|SUMMARY|LABEL)$/.test(el.tagName) && words(el)) out.push(el);
      if (el.shadowRoot) out.push(...lines(el.shadowRoot));
    });
    return out;
  };

  const start = () => {
    if (started) return;
    started = true;
    B.css.forEach((href) => {
      const l = D.createElement("link");
      l.rel = "stylesheet";
      if (href.charAt(0) === "/") l.crossOrigin = "";
      l.onload = l.onerror = () => { waiting--; };
      l.href = href;
      D.head.appendChild(l);
    });
    B.js.forEach((s) => {
      const el = D.createElement("script");
      if (s.module) { el.type = "module"; el.crossOrigin = ""; }
      el.async = false;
      el.src = s.src;
      D.head.appendChild(el);
    });
    watch();
  };

  // A page that opens goes to its top; one the visitor is already reading must not.
  const scrollTo = window.scrollTo;
  window.scrollTo = ((...to: [ScrollToOptions] | [number, number]) => {
    const top = typeof to[0] === "object" ? to[0].top : to[1];
    if (top !== 0) scrollTo.apply(window, to as [number, number]);
  }) as typeof window.scrollTo;

  const drop = () => {
    window.scrollTo = scrollTo;
    copy.remove();
    D.getElementById("vac-print-css")?.remove();
    H.removeAttribute(attr);
  };

  const drawn = () => {
    const mine = copy.querySelectorAll(".catalogue-html-section").length;
    const theirs = Array.from(root.querySelectorAll(".catalogue-html-section"));
    return (
      waiting <= 0 &&
      theirs.length >= mine &&
      theirs.every((h) => (h.shadowRoot?.childElementCount ?? 0) > 1) &&
      root.querySelectorAll("form").length >= copy.querySelectorAll("form").length &&
      (mine > 0 || words(root).length >= words(copy).length * 0.8)
    );
  };

  const takeOver = () => {
    const from = usable(copy);
    const to = usable(root);
    const active = focused();
    const activeAt = active ? from.indexOf(active as HTMLElement) : -1;
    from.forEach((el, i) => {
      const twin = to[i] as HTMLInputElement | undefined;
      if (!twin || twin.tagName !== el.tagName) return;
      if (el.tagName === "SUMMARY") {
        (twin.parentElement as HTMLDetailsElement).open = (el.parentElement as HTMLDetailsElement).open;
      } else if (el.tagName === "INPUT" || el.tagName === "TEXTAREA") {
        const field = el as HTMLInputElement;
        if (field.value === field.defaultValue) return;
        // React only hears about a value set through the element's own setter.
        const proto = el.tagName === "INPUT" ? HTMLInputElement.prototype : HTMLTextAreaElement.prototype;
        Object.getOwnPropertyDescriptor(proto, "value")!.set!.call(twin, field.value);
        twin.dispatchEvent(new Event("input", { bubbles: true }));
      }
    });
    const y = window.scrollY;
    const line = lines(copy).find((el) => {
      const r = el.getBoundingClientRect();
      return r.height > 0 && r.top >= 0 && r.top < window.innerHeight;
    });
    const lineTop = line ? line.getBoundingClientRect().top : 0;
    const twin = line && lines(root).find((el) => el.tagName === line.tagName && words(el) === words(line));
    drop();
    const place = y > 0 && twin ? window.scrollY + twin.getBoundingClientRect().top - lineTop : y;
    if (Math.abs(window.scrollY - place) > 1) window.scrollTo({ top: place, left: 0, behavior: "instant" });
    if (activeAt >= 0) to[activeAt]?.focus({ preventScroll: true });
    if (tapped) {
      const again = to[tapped.at];
      if (again && words(again) === tapped.text) {
        // A dropdown opens on a key or a press, not on a scripted click.
        if (again.getAttribute("role") === "combobox") {
          again.focus({ preventScroll: true });
          again.dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", bubbles: true }));
        } else again.click();
      }
    }
  };

  const watch = () => {
    let ready = 0;
    const began = Date.now();
    const t = setInterval(() => {
      const now = Date.now();
      if (!ready && drawn()) ready = now;
      // A moment for the app's own reveal effects to finish, and never in the middle of a word.
      if (ready && now - ready > 900 && now - lastKey > 500) {
        clearInterval(t);
        requestAnimationFrame(takeOver);
      } else if (!ready && now - began > 25000) {
        clearInterval(t);
        // The app drew something else (or a sign-in): show it. Drew nothing: the copy stays readable.
        if (words(root)) drop();
      }
    }, 100);
  };

  let signedIn: string | null = null;
  try {
    signedIn = localStorage.getItem("accessToken") || localStorage.getItem("CapacitorStorage.accessToken");
  } catch { /* storage is blocked: a visitor */ }
  if (signedIn || !("shadowRootMode" in HTMLTemplateElement.prototype) || /accessToken|refreshToken/.test(location.hash)) {
    drop();
    start();
    return;
  }

  ["pointerdown", "pointermove", "touchstart", "wheel", "scroll", "keydown", "focusin"].forEach((name) =>
    window.addEventListener(name, start, { passive: true, capture: true, once: true })
  );
  D.addEventListener("keydown", () => { lastKey = Date.now(); }, true);
  D.addEventListener("submit", (e) => { if (copy.isConnected) e.preventDefault(); }, true);
  D.addEventListener(
    "click",
    (e) => {
      if (!copy.isConnected || !e.composedPath().includes(copy)) return;
      const el = e.composedPath().find((n) => n instanceof Element && n.matches(USABLE)) as HTMLElement | undefined;
      if (!el || /^(INPUT|SELECT|TEXTAREA|LABEL|SUMMARY)$/.test(el.tagName)) return;
      const href = el.tagName === "A" ? el.getAttribute("href") : null;
      if (href && href.charAt(0) !== "#") return; // a real address: the browser follows it
      e.preventDefault();
      tapped = { at: usable(copy).indexOf(el), text: words(el) };
      el.style.opacity = "0.7";
      start();
    },
    true
  );
  const later = () => setTimeout(start, idleMs);
  if (D.readyState === "complete") later();
  else window.addEventListener("load", later, { once: true });
}

const attr = (v: string) => v.replace(/&/g, "&amp;").replace(/"/g, "&quot;").replace(/</g, "&lt;");
const inScript = (v: unknown) => JSON.stringify(v).replace(/</g, "\\u003c");

/**
 * The app's index.html with the printed page in it. The app's own files are taken out of the
 * document and handed to the script above, so nothing holds up the first paint. null when
 * index.html is not what this expects; the caller then sends it as it is.
 * `forCrawler`: the head already carries the page's tags.
 */
export function composePrint(indexHtml: string, print: PrintedPage, forCrawler = false): string | null {
  const headEnd = indexHtml.indexOf("</head>");
  if (headEnd < 0 || !indexHtml.includes('<div id="root"></div>')) return null;
  const css: string[] = [];
  const js: { src: string; module: boolean }[] = [];
  const read = (tag: string, name: string) => (new RegExp(`\\s${name}="([^"]*)"`).exec(tag)?.[1] ?? "").replace(/&amp;/g, "&");
  let head = indexHtml.slice(0, headEnd).replace(/<!--[\s\S]*?-->/g, "");
  head = head
    .replace(/<link\b[^>]*\brel="(stylesheet|modulepreload)"[^>]*>/g, (tag, rel) => {
      if (rel === "stylesheet") css.push(read(tag, "href"));
      return "";
    })
    .replace(/<script\b[^>]*\bsrc="[^"]*"[^>]*><\/script>/g, (tag) => {
      js.push({ src: read(tag, "src"), module: /type="module"/.test(tag) });
      return "";
    });
  if (!css.some((h) => h.startsWith("/assets/")) || !js.some((s) => s.module && s.src.startsWith("/assets/"))) return null;
  if (!forCrawler) {
    head = head
      .replace(/<title>[\s\S]*?<\/title>/, () => `<title>${print.title.replace(/&/g, "&amp;").replace(/</g, "&lt;")}</title>`)
      .replace(/<meta\s+name="(description|viewport)"[^>]*>/g, "");
    head += print.head;
  }
  head = head.replace(
    /<html\b([^>]*)>/,
    (_, rest: string) =>
      `<html${rest.replace(/\s(class|style)="[^"]*"/g, "")} class="${attr(print.htmlClass)}" style="${attr(print.htmlStyle)}" ${PRINT_ATTR}="">`
  );
  if (!head.includes(PRINT_ATTR)) return null;
  const fonts = print.fonts
    .map((href) => `<link rel="preload" as="font" type="font/woff2" crossorigin href="${attr(href)}">`)
    .join("");
  const own =
    `html[${PRINT_ATTR}] #root{position:absolute;top:0;left:0;right:0;visibility:hidden;pointer-events:none}` +
    `html[${PRINT_ATTR}] #boot-splash{display:none}`;
  // A bundler that keeps function names wraps them in a helper which does not exist in the page.
  const source = handOver.toString();
  const helpers = [...new Set(source.match(/\b__name\d*\b/g) ?? [])].map((n) => `var ${n}=function(f){return f};`).join("");
  const script = `(function(){${helpers}(${source})(${inScript({ css, js })},${inScript(PRINT_ATTR)},${IDLE_START_MS})})()`;
  const body = indexHtml
    .slice(headEnd)
    .replace(/<body[^>]*>/, (tag) => `${tag}<div id="vac-print">${print.body}</div>`)
    .replace("</body>", () => `<script>${script}</script></body>`);
  return `${head}${fonts}<style id="vac-print-css">${print.css}</style><style>${own}</style>${body}`;
}

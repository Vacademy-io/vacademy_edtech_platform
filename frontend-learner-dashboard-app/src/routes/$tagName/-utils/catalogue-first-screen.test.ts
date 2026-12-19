/**
 * The pre-built first screen of a catalogue home page (functions/_middleware.ts):
 * only listed hosts get it, everything it cannot reproduce safely leaves the page
 * exactly as before.
 */
import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";
import {
    embedFonts,
    firstScreenSource,
    injectFirstScreen,
    isSafeUrl,
    lettersOf,
    pickFontFaces,
    toStrictCss,
    toStrictHtml,
} from "./catalogue-first-screen";

const HERO_HTML =
    '<section class="ph"><h1>Best <em>companion</em></h1><p class="ph-lead">Free classes &amp; PDFs from ₹10.</p>' +
    '<a class="b" href="/pdf" data-vacademy="route" data-route="pdf">Explore</a></section>';
const HERO_CSS = ".ph{font-family:var(--catalogue-body-font,Inter),sans-serif;--glow:#000;background:var(--glow)}";

const catalogue = (over: { global?: object; component?: object } = {}) => ({
    globalSettings: {
        fonts: { enabled: true, family: "Inter, sans-serif" },
        layout: {
            header: {
                type: "header",
                props: { logo: "https://d1om4dxj9e7kkd.cloudfront.net/logo.png", title: "Main <Academy>" },
                style: { customClass: "dark", backgroundColor: "#07060C" },
            },
            footer: {},
        },
        ...over.global,
    },
    pages: [{ id: "home", route: "home", components: [{ type: "htmlBlock", props: { html: HERO_HTML, css: HERO_CSS }, ...over.component }] }],
});

const FONT_CSS = [
    ["latin-ext", "U+20A0-20AB, U+20AD-20C0"],
    ["cyrillic", "U+0400-045F"],
    ["latin", "U+0000-00FF"],
]
    .map(([name, range]) => `@font-face{font-family:'Inter';src: url(https://fonts.gstatic.com/s/inter/${name}.woff2) format('woff2');unicode-range: ${range};}`)
    .join("\n");

describe("toStrictHtml", () => {
    it("keeps allowed markup", () => {
        expect(toStrictHtml(HERO_HTML)).toBe(HERO_HTML);
    });

    it.each([
        ["a script", "<p>x</p><script>alert(1)</script>"],
        ["an event handler", '<img src="https://a.b/c.png" onerror="alert(1)">'],
        ["an unspaced event handler", '<img/onerror=alert(1) src="https://a.b/c.png">'],
        ["a javascript: link", '<a href="javascript:alert(1)">x</a>'],
        ["an entity-hidden scheme", '<a href="javascript&#58;alert(1)">x</a>'],
        ["a protocol-relative link", '<a href="//evil.example">x</a>'],
        ["a tag outside the list", "<iframe></iframe>"],
        ["a nested template", "<template></template>"],
        ["a style element", "<style>p{}</style>"],
        ["an unclosed tag", '<p>x</p><img src="x" '],
        ["a placeholder", "<p>{{course.title}}</p>"],
    ])("refuses %s", (_name, html) => {
        expect(toStrictHtml(html)).toBeNull();
    });

    it("cannot be broken out of through an attribute value", () => {
        expect(toStrictHtml(`<p title='a"><script>x</script>'>y</p>`)).toBe('<p title="a&quot;>&lt;script>x&lt;/script>">y</p>');
    });

    it("accepts the links a page uses and nothing with another scheme", () => {
        expect(["/pdf", "pdf", "#top", "https://x.y/z?a=1&amp;b=2", "mailto:a@b.c", "tel:+911"].every(isSafeUrl)).toBe(true);
        expect(["data:text/html,x", "vbscript:x", " javascript:x", "/\\evil"].some(isSafeUrl)).toBe(false);
    });
});

describe("toStrictCss", () => {
    it("keeps the block's own variables and the font ones", () => {
        expect(toStrictCss(HERO_CSS)).toContain("var(--catalogue-body-font,Inter)");
    });

    it("refuses theme colours, which only exist once the app has booted", () => {
        expect(toStrictCss(".a{color:var(--primary-500)}")).toBeNull();
    });

    it("cannot close its style element", () => {
        expect(toStrictCss(".a{}</style><script>")).not.toContain("</");
    });
});

describe("firstScreenSource", () => {
    it("leaves the pictures out of the copy, so they cannot hold up the app", () => {
        const source = firstScreenSource(catalogue({ component: { props: { html: '<img src="https://a.b/c.png" alt="x">', css: "" } } }))!;
        expect(source.html).not.toContain("a.b/c.png");
        expect(source.html).toMatch(/^<img src="data:image\/gif;base64,[^"]+" data-held="" alt="x">$/);
        expect(source.css).toContain("img[data-held]{visibility:hidden}");
    });

    it("still refuses an unsafe picture address", () => {
        expect(toStrictHtml('<img src="javascript:alert(1)">', { holdImages: true })).toBeNull();
    });

    it("describes a header and a first htmlBlock", () => {
        const source = firstScreenSource(catalogue())!;
        expect(source).toMatchObject({ title: "Main <Academy>", background: "#07060C", bodyFont: "Inter" });
        expect(source.html).toContain("ph-lead");
    });

    it.each([
        ["a translated site", { global: { i18n: { baseLocale: "en" } } }],
        ["another layout block above the page", { global: { layout: { header: { type: "header" }, announcement: {} } } }],
        ["a first section that is not an htmlBlock", { component: { type: "heroSection" } }],
        ["a wrapper style the edge would miss", { component: { style: { paddingTop: "40px" } } }],
        ["a block the app may hide by a condition", { component: { showCondition: { field: "x.y", value: true } } }],
        ["a block the app may hide by the address", { component: { visibleWhen: [{ param: "p" }] } }],
        ["a shop", { global: { commerce: { publishableKey: "k" } } }],
        ["a mandatory lead form", { global: { leadCollection: { enabled: true, mandatory: true } } }],
        [
            "a header setting that could change its height",
            { global: { layout: { header: { type: "header", props: { title: "A", barSize: "compact" } } } } },
        ],
    ])("is null for %s", (_name, over) => {
        expect(firstScreenSource(catalogue(over))).toBeNull();
    });

    it("is null for an intro screen, a page that hides the header, or a page with its own header", () => {
        expect(firstScreenSource({ ...catalogue(), introPage: { enabled: true } })).toBeNull();
        const hidden = catalogue();
        Object.assign(hidden.pages[0]!, { hideSiteChrome: true });
        expect(firstScreenSource(hidden)).toBeNull();
        const own = catalogue();
        own.pages[0]!.components.push({ type: "header", props: {} } as never);
        expect(firstScreenSource(own)).toBeNull();
    });

    it("still covers a lead form that is optional, and follows a dark page", () => {
        expect(firstScreenSource(catalogue({ global: { leadCollection: { enabled: true, mandatory: false } } }))).not.toBeNull();
        expect(firstScreenSource(catalogue({ global: { mode: "dark" } }))).toMatchObject({ pageColor: "#f8fafc" });
    });
});

describe("pickFontFaces", () => {
    it("declares the subsets the text uses and preloads only the ones that draw much of it", () => {
        const fonts = pickFontFaces(FONT_CSS, "Free PDFs for every exam ₹10");
        expect(fonts.css).toContain("latin-ext.woff2");
        expect(fonts.css).not.toContain("cyrillic");
        expect(fonts.preload).toEqual(["https://fonts.gstatic.com/s/inter/latin.woff2"]);
    });
});

describe("injectFirstScreen", () => {
    it("does not treat $ sequences in the block as replacement patterns", () => {
        const out = injectFirstScreen("<head></head><body></body>", { head: "<i>$&</i>", body: "<b>$'</b>" });
        expect(out).toBe("<head><i>$&</i></head><body><b>$'</b></body>");
    });
});

describe("lettersOf", () => {
    it("lists each character once", () => {
        expect(lettersOf("Best  best\n₹10")).toBe(" 01Bbest₹");
    });

    it("leaves joining and reordering scripts, and long lists, to the full font", () => {
        expect(lettersOf("Free कक्षा")).toBe("");
        expect(lettersOf("درس")).toBe("");
        expect(lettersOf(Array.from({ length: 201 }, (_, i) => String.fromCodePoint(0x4e00 + i)).join(""))).toBe("");
    });
});

describe("embedFonts", () => {
    const url = (name: string) => `https://fonts.gstatic.com/l/font?kit=${name}`;
    const face = (name: string, weight: number) =>
        `@font-face {font-family: 'Inter';font-weight: ${weight};src: url(${url(name)}) format('woff2');unicode-range: U+0-FF;}`;

    it("writes a variable font once, for its whole weight range", async () => {
        const fonts = await embedFonts(face("a", 300) + face("a", 400) + face("a", 700), async () => new Uint8Array([1, 2, 3]));
        expect(fonts).toEqual({
            css: "@font-face {font-family: 'Inter';font-weight: 300 700;src: url(data:font/woff2;base64,AQID) format('woff2');unicode-range: U+0-FF;}",
            preload: [],
            embedded: true,
        });
    });

    it("keeps separate files apart", async () => {
        const fonts = await embedFonts(face("a", 400) + face("b", 700), async (u) => new Uint8Array([u.endsWith("a") ? 1 : 2]));
        expect(fonts!.css).toContain("font-weight: 400;src: url(data:font/woff2;base64,AQ==)");
        expect(fonts!.css).toContain("font-weight: 700;src: url(data:font/woff2;base64,Ag==)");
    });

    it("gives up on a file that cannot be read, on large files, and on no files", async () => {
        expect(await embedFonts(face("a", 400), async () => null)).toBeNull();
        expect(await embedFonts(face("a", 400), async () => new Uint8Array(50 * 1024))).toBeNull();
        expect(await embedFonts("", async () => new Uint8Array([1]))).toBeNull();
    });
});

/* ── The handler ──────────────────────────────────────────────────────────── */

type OnRequest = (context: {
    request: Request;
    env: unknown;
    params: Record<string, string>;
    next: (input?: Request) => Promise<Response>;
}) => Promise<Response>;

const MIDDLEWARE = new URL("../../../../functions/_middleware.ts", import.meta.url).href;
let onRequest: OnRequest;

beforeAll(async () => {
    ({ onRequest } = (await import(/* @vite-ignore */ MIDDLEWARE)) as { onRequest: OnRequest });
});
afterEach(() => vi.unstubAllGlobals());

const SHELL = '<!doctype html><html><head><title>Course Catalogue</title></head><body><div id="root"></div></body></html>';
const BROWSER = "Mozilla/5.0 (Linux; Android 11) Chrome/124.0 Mobile Safari/537.36";

const visit = async (
    url: string,
    { env = { PRERENDER_HOSTS: "main.example" } as object, config = catalogue() as object, rootTag = "main" as string | null, fontCss = FONT_CSS, userAgent = BROWSER, fontFile = (() => new Response("", { status: 404 })) as (target: string) => Response } = {},
) => {
    const calls: string[] = [];
    vi.stubGlobal("fetch", async (input: RequestInfo | URL) => {
        const target = String(input);
        calls.push(target);
        if (target.includes("/domain-routing/v1/resolve")) {
            return Response.json({ instituteId: "inst-1", instituteName: "Main", rootCatalogueTag: rootTag });
        }
        if (target.includes("/course-catalogue/v1/institute/get/by-tag")) return Response.json({ catalogue_json: JSON.stringify(config) });
        if (target.startsWith("https://fonts.googleapis.com/")) return new Response(fontCss);
        if (target.startsWith("https://fonts.gstatic.com/")) return fontFile(target);
        return new Response("", { status: 404 });
    });
    let asked: Request | undefined;
    const request = new Request(url, { headers: { "user-agent": userAgent, accept: "text/html", "if-none-match": '"abc"' } });
    const response = await onRequest({
        request,
        env,
        params: {},
        next: async (input) => {
            asked = input;
            return new Response(SHELL, { headers: { "content-type": "text/html", etag: '"abc"' } });
        },
    });
    return { response, html: await response.text(), calls, asked };
};

describe("the edge handler", () => {
    it("adds the first screen for a listed host", async () => {
        const { html, response, asked } = await visit("https://www.main.example/?utm_source=x");
        expect(html).toContain('id="vac-first-screen"');
        expect(html).toContain('<template shadowrootmode="open">');
        expect(html).toContain('rel="preload" as="font"');
        expect(html).toContain("Main &lt;Academy&gt;");
        expect(html).toContain('<div id="root"></div>');
        expect(response.headers.get("etag")).toBeNull();
        expect(asked?.headers.get("if-none-match")).toBeNull();
    });

    it("embeds the letters it uses when Google serves them, and then needs no font or stylesheet first", async () => {
        const seen: string[] = [];
        const { html } = await visit("https://main.example/", {
            fontFile: (target: string) => {
                seen.push(target);
                return new Response(new Uint8Array([1, 2, 3]));
            },
        });
        expect(seen.length).toBeGreaterThan(0);
        expect(html).toContain("data:font/woff2;base64,AQID");
        expect(html).not.toContain('rel="preload" as="font"');
        expect(html).toContain('id="vac-first-screen"');
    });

    it.each([
        ["no host is listed", "https://main.example/", {}],
        ["another host is listed", "https://main.example/", { PRERENDER_HOSTS: "other.example" }],
        ["the address is an app screen", "https://main.example/dashboard", { PRERENDER_HOSTS: "main.example" }],
        ["the address carries another parameter", "https://main.example/?preview=true", { PRERENDER_HOSTS: "main.example" }],
    ])("serves the page as before, with no backend call, when %s", async (_name, url, env) => {
        const { html, calls, asked, response } = await visit(url, { env });
        expect(html).toBe(SHELL);
        expect(calls).toEqual([]);
        expect(asked).toBeUndefined();
        expect(response.headers.get("etag")).toBe('"abc"');
    });

    it("serves a desktop the page as before, with no backend call", async () => {
        const { html, calls } = await visit("https://main.example/", {
            userAgent: "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 Chrome/124.0 Safari/537.36",
        });
        expect(html).toBe(SHELL);
        expect(calls).toEqual([]);
    });

    it.each([
        ["the site does not serve its catalogue at /", { rootTag: null }],
        ["the block cannot be reproduced", { config: catalogue({ component: { props: { html: "<script></script>", css: "" } } }) }],
        ["the font cannot be preloaded", { fontCss: "" }],
    ])("serves the page as before when %s", async (_name, options) => {
        const { html } = await visit("https://main.example/", options);
        expect(html).toBe(SHELL);
    });
});

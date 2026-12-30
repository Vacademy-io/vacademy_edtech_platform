import { afterEach, describe, expect, it, vi } from "vitest";
import { readFileSync } from "node:fs";
import { onRequest } from "../../functions/_middleware";
import { composePrint, printedPageUrl, readPrint, type PrintedPage } from "./site-print";

const print: PrintedPage = {
  title: "IPM & more",
  head: '<meta name="description" content="About IPM"><link rel="canonical" href="https://x/ipm">',
  htmlClass: "light",
  htmlStyle: '--primary: 1; --f: "Space Grotesk"',
  css: ".a{color:red}",
  fonts: ["https://fonts.gstatic.com/a.woff2"],
  body: '<main><h1>IPM coaching costs $& less</h1><div class="catalogue-html-section"><template shadowrootmode="open"><p>Hello</p></template></div></main>',
};
// What the build makes of index.html: the entry script becomes a module, a preload and a stylesheet.
const index = readFileSync("index.html", "utf8")
  .replace(/<script type="module" src="\/src\/main\.tsx"><\/script>/, "")
  .replace(
    "</head>",
    '<script type="module" crossorigin src="/assets/index-A.js"></script><link rel="modulepreload" crossorigin href="/assets/core-A.js"><link rel="stylesheet" crossorigin href="/assets/index-A.css"></head>'
  );
const at = (address: string) => printedPageUrl(new URL(address));
const FILES = "https://site-prints.pages.dev/elevate-v3/";

describe("which addresses are printed", () => {
  it("covers the trial site's pages, with ad parameters or without", () => {
    expect(at("https://student.elevateeducation.in/elevate-v3")).toBe(`${FILES}homepage.json`);
    expect(at("https://student.elevateeducation.in/elevate-v3/")).toBe(`${FILES}homepage.json`);
    expect(at("https://student.elevateeducation.in/elevate-v3/ipm?utm_source=x&gclid=1")).toBe(`${FILES}ipm.json`);
  });

  it("leaves everything else to the app", () => {
    for (const other of [
      "https://elevateeducation.in/",
      "https://elevateeducation.in/elevate-v3",
      "https://student.elevateeducation.in/",
      "https://student.elevateeducation.in/login",
      "https://student.elevateeducation.in/elevate-v30",
      "https://student.elevateeducation.in/elevate-v3/blog/a-post",
      "https://student.elevateeducation.in/elevate-v3/..%2Fx",
      "https://student.elevateeducation.in/elevate-v3?preview=true",
      "https://student.elevateeducation.in/elevate-v3?accessToken=x",
      "https://learner.vacademy.io/elevate-v3",
    ])
      expect(at(other), other).toBeNull();
  });
});

describe("the page that is sent", () => {
  it("shows the text at once and holds the app's own files back", () => {
    const html = composePrint(index, print)!;
    const markup = html.replace(/<script[\s\S]*?<\/script>/g, "");
    expect(markup).toContain("<h1>IPM coaching costs $& less</h1>");
    expect(markup).toContain('<div id="root"></div>');
    expect(markup).not.toMatch(/<link[^>]+rel="(stylesheet|modulepreload)"/);
    expect(html).not.toMatch(/<script[^>]+src=/);
    expect(html).toContain('"css":["https://fonts.googleapis.com');
    expect(html).toContain('{"src":"/assets/index-A.js","module":true}');
  });

  it("has one title, description and canonical", () => {
    const html = composePrint(index, print)!;
    expect(html).toContain("<title>IPM &amp; more</title>");
    expect(html.match(/<title>/g)).toHaveLength(1);
    expect(html.match(/<meta name="description"/g)).toHaveLength(1);
    expect(html.match(/rel="canonical"/g)).toHaveLength(1);
    expect(html).toContain('style="--primary: 1; --f: &quot;Space Grotesk&quot;"');
  });

  it("is given up when the page or the print is not what is expected", () => {
    expect(composePrint("<html><head></head><body></body></html>", print)).toBeNull();
    expect(composePrint(index.replace("/assets/index-A.css", "/x.css"), print)).toBeNull();
    expect(readPrint({ ...print, body: "<script>1</script>" })).toBeNull();
    expect(readPrint({ ...print, css: "</style><b>" })).toBeNull();
    expect(readPrint({ title: "x" })).toBeNull();
    expect(readPrint(null)).toBeNull();
    expect(readPrint(print)).toEqual(print);
  });
});

describe("at the edge", () => {
  afterEach(() => vi.unstubAllGlobals());
  const visit = async (address: string, ua: string, file: () => Promise<Response>) => {
    vi.stubGlobal("fetch", vi.fn((u: string | Request) => (String(u).startsWith(FILES) ? file() : Promise.reject(new Error("offline")))));
    const seen: Request[] = [];
    const response = await onRequest({
      request: new Request(address, { headers: { "user-agent": ua, accept: "text/html", "if-none-match": '"old"' } }),
      env: {},
      params: {},
      next: async (r?: Request) => {
        if (r) seen.push(r);
        return new Response(index, { headers: { "content-type": "text/html", etag: '"app"' } });
      },
    } as never);
    return { response, html: await response.text(), seen };
  };
  const page = "https://student.elevateeducation.in/elevate-v3/ipm";
  const ok = async () => new Response(JSON.stringify(print));

  it("sends a visitor the printed page, never a 304 of it, still hidden from search", async () => {
    const { response, html, seen } = await visit(page, "Mozilla/5.0", ok);
    expect(html).toContain('id="vac-print"');
    expect(response.headers.get("etag")).toBeNull();
    expect(seen[0].headers.get("if-none-match")).toBeNull();
    expect(response.headers.get("x-robots-tag")).toBe("noindex");
  });

  it("sends the app's page when the file is missing, broken or unreachable", async () => {
    for (const file of [
      async () => new Response("", { status: 404 }),
      async () => new Response("<html>"),
      () => Promise.reject(new Error("down")),
    ])
      expect((await visit(page, "Mozilla/5.0", file)).html).toBe(index);
  });

  it("does not ask for a file on any other address", async () => {
    const file = vi.fn(ok);
    const { html } = await visit("https://student.elevateeducation.in/login", "Mozilla/5.0", file);
    expect(file).not.toHaveBeenCalled();
    expect(html).toBe(index);
  });
});

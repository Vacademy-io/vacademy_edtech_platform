/**
 * The edge middleware's crawler branch (functions/_middleware.ts):
 *  - AI search and answer engines get the same filled-in head as Googlebot;
 *    a normal browser still gets the untouched shell.
 *  - A site under a path (/books) on a host whose root is the institute's main
 *    site names the main site's organisation; every other host is unchanged.
 */
import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";

type OnRequest = (context: {
  request: Request;
  env: unknown;
  params: Record<string, string>;
  next: () => Promise<Response>;
}) => Promise<Response>;

const MIDDLEWARE = new URL("../../../../functions/_middleware.ts", import.meta.url).href;
let onRequest: OnRequest;

beforeAll(async () => {
  ({ onRequest } = (await import(/* @vite-ignore */ MIDDLEWARE)) as { onRequest: OnRequest });
});

const INDEX_HTML = `<!doctype html>
<html lang="en">
  <head>
    <meta name="description" content="Learning Platform" />
    <title>Course Catalogue</title>
  </head>
  <body><div id="root"></div></body>
</html>`;

const MAIN = {
  pages: [
    { id: "home", route: "homepage", title: "Home", components: [] },
    { id: "commerce", route: "commerce", title: "Commerce", seo: { metaTitle: "Commerce Coaching" }, components: [] },
  ],
  globalSettings: { seo: { organization: { name: "Main Academy", telephone: "+91 90000 00000" } } },
};
const BOOKS = {
  pages: [{ id: "chart", route: "chart-books", title: "Chart Books", seo: { metaTitle: "Chart Books" }, components: [] }],
  globalSettings: { seo: { organization: { name: "MAIN ACADEMY BOOKS" } } },
};

const crawl = async (
  url: string,
  ua: string,
  routing: { rootCatalogueTag?: string | null } = { rootCatalogueTag: "main" },
): Promise<string> => {
  vi.stubGlobal("fetch", async (input: RequestInfo | URL) => {
    const target = String(input);
    if (target.includes("/domain-routing/v1/resolve")) {
      return new Response(
        JSON.stringify({ instituteId: "inst-1", instituteName: "Main Academy", instituteLogoFileId: "", ...routing }),
        { headers: { "content-type": "application/json" } },
      );
    }
    if (target.includes("/course-catalogue/v1/institute/get/by-tag")) {
      const tag = new URL(target).searchParams.get("tagName");
      const cfg = tag === "main" ? MAIN : tag === "books" ? BOOKS : null;
      if (!cfg) return new Response("", { status: 404 });
      return new Response(JSON.stringify({ catalogue_json: JSON.stringify(cfg) }), {
        headers: { "content-type": "application/json" },
      });
    }
    return new Response("", { status: 404 });
  });
  const response = await onRequest({
    request: new Request(url, { headers: { "user-agent": ua } }),
    env: {},
    params: {},
    next: async () => new Response(INDEX_HTML, { headers: { "content-type": "text/html; charset=utf-8" } }),
  });
  return response.text();
};

const graphOf = (html: string): Array<Record<string, unknown>> => {
  const m = html.match(/<script type="application\/ld\+json">(.*?)<\/script>/s);
  if (!m) throw new Error("no JSON-LD");
  return (JSON.parse(m[1]) as { "@graph": Array<Record<string, unknown>> })["@graph"];
};
const ofType = (graph: Array<Record<string, unknown>>, type: string) => graph.find((n) => n["@type"] === type)!;

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("AI crawlers get the pre-rendered head", () => {
  const AI_AGENTS = [
    "Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko); compatible; GPTBot/1.1; +https://openai.com/gptbot",
    "Mozilla/5.0 (compatible; OAI-SearchBot/1.0; +https://openai.com/searchbot)",
    "Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko); compatible; ChatGPT-User/1.0; +https://openai.com/bot",
    "Mozilla/5.0 (compatible; PerplexityBot/1.0; +https://perplexity.ai/perplexitybot)",
    "Mozilla/5.0 (compatible; Perplexity-User/1.0; +https://perplexity.ai/perplexity-user)",
    "Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko; compatible; ClaudeBot/1.0; +claudebot@anthropic.com)",
    "Mozilla/5.0 (compatible; Claude-SearchBot/1.0)",
    "Mozilla/5.0 (compatible; Claude-User/1.0)",
  ];
  for (const ua of AI_AGENTS) {
    it(`fills the page title for ${ua.match(/[A-Za-z-]+(?=\/1\.)/)?.[0]}`, async () => {
      const html = await crawl("https://main.example/commerce", ua);
      expect(html).toContain("<title>Commerce Coaching</title>");
      expect(html).not.toContain("Course Catalogue");
    });
  }

  it("leaves a normal browser on the untouched shell", async () => {
    const html = await crawl(
      "https://main.example/commerce",
      "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36",
    );
    expect(html).toBe(INDEX_HTML);
  });
});

describe("organisation in JSON-LD", () => {
  it("a path site on a host with a main site names the main site's organisation", async () => {
    const graph = graphOf(await crawl("https://main.example/books/chart-books", "Googlebot/2.1"));
    const org = ofType(graph, "EducationalOrganization");
    expect(org["@id"]).toBe("https://main.example/#organization");
    expect(org.url).toBe("https://main.example/");
    expect(org.name).toBe("Main Academy");
    expect(org.telephone).toBe("+91 90000 00000");
    const site = ofType(graph, "WebSite");
    expect(site["@id"]).toBe("https://main.example/books#website");
    expect(site.publisher).toEqual({ "@id": "https://main.example/#organization" });
  });

  it("the main site itself is unchanged", async () => {
    const graph = graphOf(await crawl("https://main.example/commerce", "Googlebot/2.1"));
    const org = ofType(graph, "EducationalOrganization");
    expect(org["@id"]).toBe("https://main.example/#organization");
    expect(org.name).toBe("Main Academy");
    expect(ofType(graph, "WebSite").name).toBe("Main Academy");
  });

  it("a path site on a host with no main site keeps its own organisation", async () => {
    const graph = graphOf(
      await crawl("https://portal.example/books/chart-books", "Googlebot/2.1", { rootCatalogueTag: null }),
    );
    const org = ofType(graph, "EducationalOrganization");
    expect(org["@id"]).toBe("https://portal.example/books#organization");
    expect(org.url).toBe("https://portal.example/books");
    expect(org.name).toBe("MAIN ACADEMY BOOKS");
    expect(ofType(graph, "WebSite").name).toBe("MAIN ACADEMY BOOKS");
  });
});

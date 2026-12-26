/**
 * Wrong addresses answer 404 at the edge (functions/_middleware.ts); a real page, an app
 * screen, and anything the backend is not sure about keep the answer they always had.
 */
import { readdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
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
afterEach(() => {
  vi.unstubAllGlobals();
});

const SHELL = "<!doctype html><html><head><title>App</title></head><body></body></html>";
const CHROME = "Mozilla/5.0 (Linux; Android 13) Chrome/131.0 Mobile Safari/537.36";
const GOOGLEBOT = "Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)";

const SITES: Record<string, unknown[]> = {
  main: [
    { id: "home", route: "homepage" },
    { id: "p-about", route: "About", aliases: ["our-story"] },
    { id: "p-blog", route: "blog", components: [{ type: "blog" }] },
    { id: "p-careers", route: "careers", components: [{ type: "blog" }, { type: "jobOpenings" }] },
  ],
  books: [{ id: "home", route: "homepage" }],
};
const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });

interface Opts {
  ua?: string;
  method?: string;
  rootTag?: string | null;
  /** The Pages variable PRERENDER_HOSTS: the hosts whose visitors may wait for a lookup. */
  hosts?: string;
  /** Answers instead of the normal backend for matching addresses. */
  backend?: (target: URL) => Response | Promise<Response> | undefined;
}

const open = async (path: string, { ua = CHROME, method = "GET", rootTag = "main", hosts = "main.example", backend }: Opts = {}) => {
  const calls: string[] = [];
  vi.stubGlobal("fetch", async (input: RequestInfo | URL, init?: RequestInit) => {
    const target = new URL(String(input));
    calls.push(target.pathname);
    const special = backend?.(target);
    if (special) {
      return Promise.race([
        special,
        new Promise<Response>((_, reject) => init?.signal?.addEventListener("abort", () => reject(new Error("aborted")))),
      ]);
    }
    if (target.pathname.endsWith("/domain-routing/v1/resolve")) {
      return json({ instituteId: "inst-1", instituteName: "Main Academy", rootCatalogueTag: rootTag });
    }
    if (target.pathname.endsWith("/get/by-tag")) {
      const pages = SITES[(target.searchParams.get("tagName") || "").toLowerCase()];
      return pages ? json({ catalogue_json: JSON.stringify({ pages }) }) : json({ ex: "Catalogue not found for tag" }, 404);
    }
    if (target.pathname.endsWith("/catalogue-blog/v1/post")) {
      return target.searchParams.get("slug") === "first-post" ? json({ slug: "first-post", title: "First" }) : new Response(null, { status: 404 });
    }
    return new Response("", { status: 404 });
  });
  const res = await onRequest({
    request: new Request(`https://main.example${path}`, { method, headers: { "user-agent": ua, accept: "text/html" } }),
    env: { PRERENDER_HOSTS: hosts },
    params: {},
    next: async () => new Response(SHELL, { headers: { "content-type": "text/html; charset=utf-8", etag: '"abc"' } }),
  });
  return { status: res.status, body: await res.text(), headers: res.headers, calls };
};

describe("addresses that lead nowhere", () => {
  it.each(["/no-such-page", "/wrong/deep/page", "/no-such-page/x", "/blog/no-such-post", "/no-such-page/"])(
    "%s answers 404 with the app's page, for visitors and for search engines",
    async (path) => {
      for (const ua of [CHROME, GOOGLEBOT]) {
        const res = await open(path, { ua });
        expect(res.status).toBe(404);
        expect(res.body).toContain('<meta name="robots" content="noindex" />');
        expect(res.body).not.toContain("canonical");
        expect(res.headers.get("etag")).toBeNull();
        expect(res.headers.get("cache-control")).toBe("no-store");
      }
    },
  );
});

describe("a website that has not opted in", () => {
  it("answers search engines 404, and costs its visitors no lookup", async () => {
    expect((await open("/no-such-page", { hosts: "", ua: GOOGLEBOT })).status).toBe(404);
    const visitor = await open("/no-such-page", { hosts: "" });
    expect([visitor.status, visitor.body, visitor.calls]).toEqual([200, SHELL, []]);
  });
});

describe("real addresses stay 200", () => {
  it.each([
    "/", "/home", "/about", "/ABOUT", "/about/", "/our-story", "/p-about", "/blog", "/blog/first-post", "/about/anything",
    "/careers/some-job", "/main", "/main/about", "/books", "/books/shop/x", "/123",
    "/0b7cf0f0-1111-4222-8333-444455556666", "/any/0b7cf0f0-1111-4222-8333-444455556666",
    "/no-such-page?preview=true", "/p/some-product", "/cart", "/file.txt",
  ])("%s", async (path) => {
    for (const ua of [CHROME, GOOGLEBOT]) expect((await open(path, { ua })).status).toBe(200);
  });

  it("every app screen, public folder and edge function, even when the backend knows none of them", async () => {
    const names = (dir: string) =>
      readdirSync(fileURLToPath(new URL(dir, import.meta.url)), { withFileTypes: true })
        .filter((d) => d.isDirectory() && !/^[-$_(]/.test(d.name))
        .map((d) => d.name);
    const segments = [...names("../../../routes/"), ...names("../../../../public/"), ...names("../../../../functions/")];
    expect(segments.length).toBeGreaterThan(50);
    for (const segment of segments) {
      if (segment === ".well-known") continue; // files only: see catalogue-edge-llms.test.ts
      const res = await open(`/${segment}/x`);
      expect([segment, res.status, res.calls.length]).toEqual([segment, 200, 0]);
    }
  });

  it("a learner portal, which serves no website at its root", async () => {
    expect((await open("/no-such-page", { rootTag: null })).status).toBe(200);
  });

  it("anything but a page request", async () => {
    expect((await open("/no-such-page", { method: "POST" })).status).toBe(200);
  });
});

describe("when the backend is not sure, nothing changes", () => {
  const at = (part: string, answer: () => Response | Promise<Response>) => (target: URL) =>
    target.pathname.includes(part) ? answer() : undefined;
  const gateway404 = () => new Response("<html><h1>404 Not Found</h1></html>", { status: 404 });

  it.each([
    ["the domain lookup fails", at("resolve", () => new Response("", { status: 503 }))],
    ["the site lookup fails", at("by-tag", () => new Response("", { status: 500 }))],
    ["a gateway answers for the backend", at("by-tag", gateway404)],
    ["the answer is not what was asked for", at("by-tag", () => json({}))],
    ["the backend never answers", at("by-tag", () => new Promise<Response>(() => {}))],
    [
      "only the second site's lookup fails",
      (t: URL) => (t.searchParams.get("tagName") === "no-such-page" ? new Response("", { status: 502 }) : undefined),
    ],
  ])("%s", async (_name, backend) => {
    const res = await open("/no-such-page", { backend });
    expect(res.status).toBe(200);
    expect(res.body).toBe(SHELL);
  });

  it("a post lookup that fails", async () => {
    for (const answer of [() => new Response("", { status: 500 }), gateway404]) {
      expect((await open("/blog/first-post", { backend: at("/post", answer) })).status).toBe(200);
    }
  });
});

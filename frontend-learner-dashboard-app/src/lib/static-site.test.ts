import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";
import { installStaticPageLinks, isHiddenFromSearch, STATIC_SITES, staticSiteOf, staticTarget, type StaticSite } from "./static-site";

const ORIGIN = STATIC_SITES["elevateeducation.in"].origin;
const site = STATIC_SITES["elevateeducation.in"] as { live: boolean } & StaticSite;
const wasLive = site.live;
const setLive = (live: boolean) => { (site as { live: boolean }).live = live; };
afterEach(() => { setLive(wasLive); vi.unstubAllGlobals(); });

type OnRequest = (c: unknown) => Promise<Response>;
let onRequest: OnRequest;
beforeAll(async () => {
  ({ onRequest } = (await import(/* @vite-ignore */ new URL("../../functions/_middleware.ts", import.meta.url).href)) as { onRequest: OnRequest });
});

const at = (path: string, host = "elevateeducation.in") => {
  const u = new URL(`https://${host}${path}`);
  return staticTarget(u)?.url.replace(ORIGIN, "") ?? null;
};

describe("which addresses are files", () => {
  it("pages, guides and assets are; the builder's pages and app screens are not", () => {
    setLive(true);
    expect(["/", "/ipm", "/ipm/", "/CUET", "/guides", "/guides/jipmat", "/guides/a-new-one", "/?utm_source=x", "/ca?plain=1", "/site-assets/js/base.js"].map((p) => at(p)))
      .toEqual(["/", "/ipm/", "/ipm/", "/cuet/", "/guides/", "/guides/jipmat/", "/guides/a-new-one/", "/", "/ca/", "/site-assets/js/base.js"]);
    for (const p of ["/blog", "/blog/ipmat-eligibility", "/cuet-handbook", "/college-directory", "/privacy", "/books", "/board-marathon", "/login", "/dashboard", "/ipm/x", "/guides/a/b", "/elevate-v3/ipm", "/assets/x.js"])
      expect(at(p)).toBeNull();
  });
  it("sign-in returns and the editor's preview stay with the app", () => {
    setLive(true);
    for (const p of ["/?lc=1", "/?sso_code=1", "/?accessToken=a&refreshToken=b", "/ipm?preview=true"]) expect(at(p)).toBeNull();
  });
  it("no other host, and nothing while the site is off", () => {
    setLive(true);
    expect([at("/ipm", "student.elevateeducation.in"), at("/ipm", "learner.vacademy.io"), at("/", "constructor")]).toEqual([null, null, null]);
    expect(at("/ipm", "www.elevateeducation.in")).toBe("/ipm/");
    setLive(false);
    expect([at("/"), at("/site-assets/a.css"), staticSiteOf("elevateeducation.in")]).toEqual([null, null, null]);
  });
  it("the draft site is hidden from search engines, and only it", () => {
    expect(isHiddenFromSearch("student.elevateeducation.in", "/elevate-v3/ipm")).toBe(true);
    expect(isHiddenFromSearch("elevateeducation.in", "/elevate-v3")).toBe(true);
    expect(isHiddenFromSearch("elevateeducation.in", "/elevate-v3x")).toBe(false);
    expect(isHiddenFromSearch("elevateeducation.in", "/")).toBe(false);
    expect(isHiddenFromSearch("learner.vacademy.io", "/elevate-v3")).toBe(false);
  });
});

describe("the edge", () => {
  const SHELL = "<html><head><title>App</title></head><body></body></html>";
  const open = async (path: string, file: () => Response | Promise<Response>, init: RequestInit = {}, host = "elevateeducation.in") => {
    const asked: Array<[string, RequestInit | undefined]> = [];
    vi.stubGlobal("fetch", async (input: RequestInfo | URL, i?: RequestInit) => {
      const u = String(input);
      if (u.startsWith(ORIGIN)) { asked.push([u.replace(ORIGIN, ""), i]); return file(); }
      if (u.includes("/domain-routing/")) return Response.json({ instituteId: "i", instituteName: "E", rootCatalogueTag: "Elevate" });
      if (u.includes("/get/by-tag")) return Response.json({ catalogue_json: JSON.stringify({ pages: [{ route: "homepage" }, { route: "ipm" }, { route: "blog" }] }) });
      return new Response("", { status: 404 });
    });
    const res = await onRequest({
      request: new Request(`https://${host}${path}`, init), env: {}, params: {},
      next: async () => new Response(SHELL, { headers: { "content-type": "text/html" } }),
    });
    return { res, asked };
  };
  const page = () => new Response("<h1>IPM</h1>", { headers: { "content-type": "text/html", "x-robots-tag": "noindex, nofollow", etag: '"1"' } });

  it("gives visitors and crawlers the same file, open to search engines", async () => {
    setLive(true);
    for (const ua of ["Mozilla/5.0 Chrome/131", "GPTBot/1.2", "Googlebot/2.1"]) {
      const { res, asked } = await open("/ipm", page, { headers: { "user-agent": ua, cookie: "accessToken=secret" } });
      expect([res.status, await res.text(), res.headers.get("x-robots-tag"), res.headers.get("etag")]).toEqual([200, "<h1>IPM</h1>", null, '"1"']);
      expect(asked[0][0]).toBe("/ipm/");
      expect(new Headers(asked[0][1]?.headers).get("cookie")).toBeNull();
    }
  });
  it("passes on partial video requests, 304 and a missing file's 404", async () => {
    setLive(true);
    const video = await open("/site-assets/video/a.mp4", () => new Response("ab", { status: 206, headers: { "content-range": "bytes 0-1/9" } }), { headers: { range: "bytes=0-1" } });
    expect([video.res.status, video.res.headers.get("content-range"), new Headers(video.asked[0][1]?.headers).get("range")]).toEqual([206, "bytes 0-1/9", "bytes=0-1"]);
    expect((await open("/ipm", () => new Response(null, { status: 304 }))).res.status).toBe(304);
    expect((await open("/site-assets/no.png", () => new Response("x", { status: 404 }))).res.status).toBe(404);
  });
  it("falls back to the app when the files are down", async () => {
    setLive(true);
    for (const down of [() => new Response("", { status: 503 }), () => Promise.reject(new Error("down"))])
      expect(await (await open("/ipm", down)).res.text()).toBe(SHELL);
  });
  it("asks for nothing while off, on other hosts, or for builder pages", async () => {
    expect((await open("/ipm", page)).asked).toEqual([]);
    setLive(true);
    expect((await open("/ipm", page, {}, "learner.vacademy.io")).asked).toEqual([]);
    expect((await open("/blog", page)).asked).toEqual([]);
    expect((await open("/ipm", page, { method: "POST" })).asked).toEqual([]);
  });
  it("lists each page once in the sitemap", async () => {
    setLive(true);
    const xml = await (await open("/sitemap.xml", page)).res.text();
    for (const loc of ["/", "/ipm", "/cuet", "/guides/", "/guides/jipmat", "/blog"]) expect(xml.split(`<loc>https://elevateeducation.in${loc}</loc>`).length).toBe(2);
    setLive(false);
    expect(await (await open("/sitemap.xml", page)).res.text()).not.toContain("/guides");
  });
  it("marks the draft site noindex and leaves other answers alone", async () => {
    const hidden = await open("/elevate-v3/ipm", page, {}, "student.elevateeducation.in");
    expect([hidden.res.headers.get("x-robots-tag"), await hidden.res.text()]).toEqual(["noindex", SHELL]);
    expect((await open("/blog", page)).res.headers.get("x-robots-tag")).toBeNull();
  });
});

describe("links inside the app", () => {
  const go = (live: boolean, current: string) => {
    setLive(live);
    const u = new URL(`https://elevateeducation.in${current}`);
    const location = { hostname: u.hostname, href: u.href, pathname: u.pathname, assign: vi.fn(), replace: vi.fn() };
    vi.stubGlobal("window", { location });
    const push = vi.fn(), replace = vi.fn();
    const history = { push, replace };
    installStaticPageLinks(history);
    return { history, push, replace, location };
  };
  it("to a file are loaded by the browser; the rest stay in the app", () => {
    const { history, push, replace, location } = go(true, "/blog");
    history.push("/ipm#fees");
    history.replace("/");
    expect([location.assign.mock.calls, location.replace.mock.calls]).toEqual([[["https://elevateeducation.in/ipm#fees"]], [["https://elevateeducation.in/"]]]);
    expect([push.mock.calls.length, replace.mock.calls.length]).toEqual([0, 0]);
    history.push("/blog/a", ...(["state"] as never[]));
    expect(push).toHaveBeenCalledWith("/blog/a", "state");
  });
  it("to the address already open stay in the app, so files that are down cannot loop", () => {
    const { history, replace, location } = go(true, "/ipm/");
    history.replace("/ipm?x=1");
    expect([replace.mock.calls.length, location.replace.mock.calls.length]).toEqual([1, 0]);
  });
  it("are untouched while the site is off", () => {
    const { history, push } = go(false, "/blog");
    expect(history.push).toBe(push);
  });
});

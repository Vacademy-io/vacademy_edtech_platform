/**
 * /llms.txt at the edge (functions/_middleware.ts): the main site's
 * globalSettings.seo.llmsTxt as plain text; every host without one gets
 * exactly the response it got before.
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

const SHELL = "<!doctype html><html><head><title>Course Catalogue</title></head><body></body></html>";
const LLMS = "# Main Academy\r\n\r\n> Coaching for commerce.\r\n\r\n## Courses\r\n- [Commerce](https://main.example/commerce)\r\n";

const get = async (
  url: string,
  opts: { rootCatalogueTag?: string | null; llmsTxt?: unknown; method?: string } = {},
): Promise<Response> => {
  const { rootCatalogueTag = "main", method = "GET" } = opts;
  // An explicit undefined means "no llms.txt", so no destructuring default here.
  const llmsTxt = "llmsTxt" in opts ? opts.llmsTxt : LLMS;
  vi.stubGlobal("fetch", async (input: RequestInfo | URL) => {
    const target = String(input);
    if (target.includes("/domain-routing/v1/resolve")) {
      return new Response(JSON.stringify({ instituteId: "inst-1", instituteName: "Main Academy", rootCatalogueTag }), {
        headers: { "content-type": "application/json" },
      });
    }
    if (target.includes("/course-catalogue/v1/institute/get/by-tag")) {
      const cfg = { pages: [{ id: "home", route: "homepage", title: "Home" }], globalSettings: { seo: { llmsTxt } } };
      return new Response(JSON.stringify({ catalogue_json: JSON.stringify(cfg) }), {
        headers: { "content-type": "application/json" },
      });
    }
    return new Response("", { status: 404 });
  });
  return onRequest({
    request: new Request(url, { method, headers: { "user-agent": "Mozilla/5.0 Chrome/131.0" } }),
    env: {},
    params: {},
    next: async () => new Response(SHELL, { headers: { "content-type": "text/html; charset=utf-8" } }),
  });
};

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("/llms.txt", () => {
  it("serves the main site's llms.txt as plain text with normalised line endings", async () => {
    const res = await get("https://main.example/llms.txt");
    expect(res.status).toBe(200);
    expect(res.headers.get("content-type")).toBe("text/plain; charset=utf-8");
    const body = await res.text();
    expect(body).toBe("# Main Academy\n\n> Coaching for commerce.\n\n## Courses\n- [Commerce](https://main.example/commerce)\n");
  });

  it("keeps the old response when the site has no llms.txt", async () => {
    for (const llmsTxt of [undefined, "", "   \n ", 42]) {
      const res = await get("https://main.example/llms.txt", { llmsTxt });
      expect(await res.text()).toBe(SHELL);
    }
  });

  it("keeps the old response on a host without a main site", async () => {
    const res = await get("https://portal.example/llms.txt", { rootCatalogueTag: null });
    expect(await res.text()).toBe(SHELL);
  });

  it("does not touch other paths", async () => {
    const res = await get("https://main.example/commerce/llms.txt");
    expect(await res.text()).toBe(SHELL);
  });
});

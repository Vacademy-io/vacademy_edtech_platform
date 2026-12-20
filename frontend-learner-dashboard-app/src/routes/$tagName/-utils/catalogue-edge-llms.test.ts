/**
 * /llms.txt at the edge (functions/_middleware.ts): the main site's
 * globalSettings.seo.llmsTxt as plain text. A host without one answers 404, as
 * does a missing /.well-known/ file, never the app's HTML with status 200.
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
  opts: {
    rootCatalogueTag?: string | null;
    llmsTxt?: unknown;
    method?: string;
    userAgent?: string;
    /** A static file at this address; without it Pages answers with the app's shell. */
    file?: { body: string; contentType: string };
  } = {},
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
    request: new Request(url, { method, headers: { "user-agent": opts.userAgent ?? "Mozilla/5.0 Chrome/131.0" } }),
    env: {},
    params: {},
    next: async () =>
      new Response(opts.file?.body ?? SHELL, {
        headers: { "content-type": opts.file?.contentType ?? "text/html; charset=utf-8" },
      }),
  });
};

const expectNotFound = async (res: Response) => {
  expect(res.status).toBe(404);
  expect(res.headers.get("content-type")).toBe("text/plain; charset=utf-8");
  expect(await res.text()).not.toContain("<");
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

  it("answers 404 when the site has no llms.txt", async () => {
    for (const llmsTxt of [undefined, "", "   \n ", 42]) {
      await expectNotFound(await get("https://main.example/llms.txt", { llmsTxt }));
    }
  });

  it("answers 404 on a host without a main site", async () => {
    await expectNotFound(await get("https://portal.example/llms.txt", { rootCatalogueTag: null }));
  });

  it("does not touch other paths", async () => {
    const res = await get("https://main.example/commerce/llms.txt");
    expect(await res.text()).toBe(SHELL);
  });
});

describe("/.well-known/", () => {
  it("answers 404 for a file that does not exist, to browsers and crawlers", async () => {
    for (const userAgent of ["Mozilla/5.0 Chrome/131.0", "Googlebot/2.1"]) {
      await expectNotFound(await get("https://main.example/.well-known/ard.json", { userAgent }));
    }
  });

  it("leaves the app-link files as they are", async () => {
    const files = [
      ["assetlinks.json", "application/json"],
      ["apple-app-site-association", "application/octet-stream"],
    ];
    for (const [name, contentType] of files) {
      const res = await get(`https://main.example/.well-known/${name}`, { file: { body: "[]", contentType } });
      expect(res.status).toBe(200);
      expect(res.headers.get("content-type")).toBe(contentType);
      expect(await res.text()).toBe("[]");
    }
  });
});

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { COPY_LIFETIME_SECONDS, copyKey, readCopy, shouldReplace, toCopy, type FirstScreenParts } from "./edge-first-screen-copy";

const parts = (html = "<h1>Old</h1>", embedded = true): FirstScreenParts => ({
    source: {
        logo: "", title: "Main", background: "#ffffff", barBackground: "#ffffff", foreground: "#0f172a", pageColor: "",
        html, css: "", bodyFont: null, headingFont: null, text: "Main",
    },
    fonts: { css: "", preload: [], ...(embedded ? { embedded: true } : {}) },
});
const DAY = 24 * 60 * 60 * 1000;

describe("the ready copy", () => {
    it("survives being stored, and anything else reads as no copy", () => {
        const copy = toCopy(parts(), 5);
        expect(readCopy(JSON.parse(JSON.stringify(copy)))).toEqual(copy);
        for (const bad of [null, undefined, "x", {}, { ...copy, version: 0 }, { ...copy, source: undefined }, { ...copy, fonts: {} }]) {
            expect(readCopy(bad)).toBeNull();
        }
    });

    it("is written when there is none, when the page changed, and once a day", () => {
        const kept = toCopy(parts(), 0);
        expect(shouldReplace(null, parts(), 0)).toBe(true);
        expect(shouldReplace(kept, parts(), DAY / 2)).toBe(false);
        expect(shouldReplace(kept, parts("<h1>New</h1>"), 1)).toBe(true);
        expect(shouldReplace(kept, parts(), DAY + 1)).toBe(true);
        expect(COPY_LIFETIME_SECONDS * 1000).toBeGreaterThan(2 * DAY);
    });

    it("is not replaced by one without its fonts, but is by one with them", () => {
        expect(shouldReplace(toCopy(parts("<h1>Old</h1>", true), 0), parts("<h1>Old</h1>", false), 2 * DAY)).toBe(false);
        expect(shouldReplace(toCopy(parts("<h1>Old</h1>", false), 0), parts("<h1>Old</h1>", true), 1)).toBe(true);
    });
});

/* ── The handler ──────────────────────────────────────────────────────────── */

const MIDDLEWARE = new URL("../../../../functions/_middleware.ts", import.meta.url).href;
const SHELL = '<!doctype html><html><head><title>x</title></head><body><div id="root"></div></body></html>';
const PHONE = "Mozilla/5.0 (Linux; Android 11) Chrome/124.0 Mobile Safari/537.36";
const KEY = copyKey("main.example");

const site = (headline: string, type = "htmlBlock") => ({
    globalSettings: { fonts: { enabled: false }, layout: { header: { type: "header", props: { title: "Main" } } } },
    pages: [{ id: "home", route: "home", components: [{ id: "a", type, props: { html: `<h1>${headline}</h1>`, css: "" } }] }],
});

/** A Workers KV that keeps strings, as the real one does. */
const makeStore = () => {
    const data = new Map<string, string>();
    return {
        data,
        get: vi.fn(async (key: string) => (data.has(key) ? JSON.parse(data.get(key)!) : null) as unknown),
        put: vi.fn(async (key: string, value: string) => void data.set(key, value)),
        delete: vi.fn(async (key: string) => void data.delete(key)),
    };
};

let backend: { config: object; status: number; delay: number; calls: string[] };

/** One visit. `background` settles when the work left for after the response is done. */
const visit = async (store: unknown) => {
    const later: Promise<unknown>[] = [];
    const response = await onRequest({
        request: new Request("https://main.example/", { headers: { "user-agent": PHONE, accept: "text/html" } }),
        env: { PRERENDER_HOSTS: "main.example", ...(store ? { FIRST_SCREEN_KV: store } : {}) },
        params: {},
        next: async () => new Response(SHELL, { headers: { "content-type": "text/html" } }),
        waitUntil: (work: Promise<unknown>) => void later.push(work),
    });
    return { html: await response.text(), background: () => Promise.all(later) };
};
let onRequest: (context: object) => Promise<Response>;

beforeEach(async () => {
    vi.resetModules(); // each test is a new worker instance
    ({ onRequest } = (await import(/* @vite-ignore */ MIDDLEWARE)) as { onRequest: typeof onRequest });
    backend = { config: site("Old"), status: 200, delay: 0, calls: [] };
    vi.stubGlobal("fetch", async (input: RequestInfo | URL) => {
        const target = String(input);
        backend.calls.push(target);
        if (backend.delay) await new Promise((resolve) => setTimeout(resolve, backend.delay));
        if (backend.status !== 200) return new Response("", { status: backend.status });
        return target.includes("/domain-routing/")
            ? Response.json({ instituteId: "inst-1", instituteName: "Main", rootCatalogueTag: "main" })
            : Response.json({ catalogue_json: JSON.stringify(backend.config) });
    });
});
afterEach(() => vi.unstubAllGlobals());

describe("the edge handler with a store", () => {
    it("keeps what the first visitor's page needed, and serves the next from it", async () => {
        const store = makeStore();
        const first = await visit(store);
        expect(first.html).toContain("<h1>Old</h1>");
        await first.background();
        expect(store.put).toHaveBeenCalledWith(KEY, expect.any(String), { expirationTtl: COPY_LIFETIME_SECONDS });

        backend.delay = 5000; // the backend is now far slower than anyone would wait
        const started = Date.now();
        expect((await visit(store)).html).toContain("<h1>Old</h1>");
        expect(Date.now() - started).toBeLessThan(300);
    });

    it("does not make a visitor wait past the limit, but leaves a copy for the next one", async () => {
        const store = makeStore();
        backend.delay = 600; // two calls, so 1.2 s
        const first = await visit(store);
        expect(first.html).toBe(SHELL);
        expect(store.put).not.toHaveBeenCalled();
        await first.background();
        expect((await visit(store)).html).toContain("<h1>Old</h1>");
    });

    it("picks up a published change after the response, and looks only once a minute", async () => {
        const store = makeStore();
        store.data.set(KEY, JSON.stringify(toCopy(parts(), Date.now())));
        backend.config = site("New");
        const seen = await visit(store);
        expect(seen.html).toContain("<h1>Old</h1>");
        await seen.background();
        const calls = backend.calls.length;
        expect((await visit(store)).html).toContain("<h1>New</h1>");
        expect(backend.calls.length).toBe(calls);
        expect(store.put).toHaveBeenCalledTimes(1);
    });

    it("keeps the copy while the backend is down", async () => {
        const store = makeStore();
        store.data.set(KEY, JSON.stringify(toCopy(parts(), Date.now())));
        backend.status = 503;
        const seen = await visit(store);
        await seen.background();
        expect(seen.html).toContain("<h1>Old</h1>");
        expect(store.data.has(KEY)).toBe(true);
    });

    it("drops the copy when the home page can no longer have a first screen", async () => {
        const store = makeStore();
        store.data.set(KEY, JSON.stringify(toCopy(parts(), Date.now())));
        backend.config = site("Old", "heroSection");
        await (await visit(store)).background();
        expect(store.data.has(KEY)).toBe(false);
        expect((await visit(store)).html).toBe(SHELL);
    });

    it.each([
        ["there is no store", () => null],
        ["reading fails", () => ({ ...makeStore(), get: async () => { throw new Error("KV down"); } })],
        ["writing fails", () => ({ ...makeStore(), put: async () => { throw new Error("429"); } })],
    ])("still builds the first screen when %s", async (_name, store) => {
        const seen = await visit(store());
        expect(seen.html).toContain("<h1>Old</h1>");
        await expect(seen.background()).resolves.toBeDefined();
    });

    it("builds its own when the store does not answer in time", async () => {
        const store = { ...makeStore(), get: () => new Promise(() => undefined) };
        expect((await visit(store)).html).toContain("<h1>Old</h1>");
    });
});

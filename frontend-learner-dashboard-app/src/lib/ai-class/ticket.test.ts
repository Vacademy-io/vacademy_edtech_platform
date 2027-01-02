// @vitest-environment jsdom
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { runInNewContext } from "node:vm";

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { browserName, takeTicket } from "./ticket";

const html = readFileSync(resolve(process.cwd(), "index.html"), "utf8");
const early = /<script>\s*\/\/ Sign-in hand-off([\s\S]*?)<\/script>/.exec(html)?.[1] ?? "";
/** The page's early script, run on the address this test page is at. */
const runEarly = () =>
  runInNewContext(`//${early}`, { window, location: window.location, history: window.history, sessionStorage: window.sessionStorage, localStorage: window.localStorage, URLSearchParams, Object, Date, JSON, decodeURIComponent });
const at = (address: string) => window.history.replaceState({ kept: 1 }, "", address);
const held = () => (window as unknown as Record<string, unknown>).__aiClassTicket;

describe("the pass of a class link", () => {
  beforeEach(() => window.sessionStorage.clear());
  afterEach(() => {
    vi.restoreAllMocks();
    delete (window as unknown as Record<string, unknown>).__aiClassTicket;
    at("/");
  });

  it("is out of the address before any other script runs, and the page still gets it", () => {
    for (const page of ["/ai-class-meet", "/ai-class-assist"]) {
      at(`${page}?c=s1#t=a.b%2Bc`);
      runEarly();
      expect(window.location.href).not.toContain("a.b");
      expect(window.location.pathname + window.location.search).toBe(`${page}?c=s1`);
      expect(window.history.state).toEqual({ kept: 1 });
      expect(Object.keys(window)).not.toContain("__aiClassTicket");
      expect(takeTicket("k:", "s1")).toBe("a.b+c");
    }
    expect(html.indexOf("__aiClassTicket")).toBeLessThan(html.indexOf('type="module"'));
  });

  it("is not lost when the page is loaded again before it took it", () => {
    for (const page of ["meet", "assist"]) {
      at(`/ai-class-${page}?c=s1#t=a.b%2Bc`);
      runEarly();
      delete (window as unknown as Record<string, unknown>).__aiClassTicket; // a new document: nothing of the one before
      runEarly();
      expect(held()).toBeUndefined();
      expect(takeTicket(`ai-class-${page}:`, "s1")).toBe("a.b+c");
      expect(takeTicket(`ai-class-${page}:`, "s2")).toBe("");
    }
    // The names the pages ask by.
    for (const page of ["meet", "assist"]) {
      expect(readFileSync(resolve(process.cwd(), `src/routes/ai-class-${page}/index.tsx`), "utf8")).toContain(`takeTicket("ai-class-${page}:", `);
    }
  });

  it("leaves every other address as it is", () => {
    for (const address of ["/other?c=s1#t=a.b", "/x/ai-class-meet?c=s1#t=a.b", "/ai-class-meet?c=s1#top", "/ai-class-meet?c=s1"]) {
      at(address);
      runEarly();
      expect(window.location.pathname + window.location.search + window.location.hash).toBe(address);
      expect(held()).toBeUndefined();
    }
  });

  it("is taken from the address where the early script did not run, and kept for a reload", () => {
    at("/ai-class-meet?c=s1#t=a.b");
    expect(takeTicket("k:", "s1")).toBe("a.b");
    expect(window.location.hash).toBe("");
    expect(takeTicket("k:", "s1")).toBe("a.b");
    expect(takeTicket("k:", "s2")).toBe("");
  });

  it("is not used for another class, and works where nothing can be stored", () => {
    at("/ai-class-meet?c=s1#t=a.b");
    runEarly();
    at("/ai-class-meet?c=s2");
    expect(takeTicket("k:", "s2")).toBe("");
    at("/ai-class-meet?c=s1");
    vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
      throw new Error("blocked");
    });
    expect(takeTicket("k:", "s1")).toBe("a.b");
  });
});

describe("the name a browser goes by", () => {
  beforeEach(() => window.localStorage.clear());
  afterEach(() => vi.restoreAllMocks());

  it("stays the same, is another one in another browser, and is not believed when somebody wrote something else there", () => {
    const mine = browserName();
    expect(mine).toMatch(/^[0-9a-f]{32}$/);
    expect(browserName()).toBe(mine);
    window.localStorage.setItem("ai-class-browser", "x'; --");
    expect(browserName()).toMatch(/^[0-9a-f]{32}$/);
    window.localStorage.clear();
    expect(browserName()).not.toBe(mine);
  });

  it("is there where nothing can be kept", () => {
    for (const call of ["getItem", "setItem"] as const) {
      vi.spyOn(Storage.prototype, call).mockImplementation(() => {
        throw new Error("blocked");
      });
    }
    expect(browserName()).toMatch(/^[0-9a-f]{32}$/);
  });
});

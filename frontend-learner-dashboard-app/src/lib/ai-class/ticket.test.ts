// @vitest-environment jsdom
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { runInNewContext } from "node:vm";

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { takeTicket } from "./ticket";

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

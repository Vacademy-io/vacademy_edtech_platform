// @vitest-environment jsdom
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { describe, expect, it } from "vitest";
import { isFromThisSite, pageToOpen } from "./popup-result";

const HERE = window.location.origin;

describe("sign-in popup result", () => {
  it("is taken from a page of this site only", () => {
    expect(isFromThisSite({ origin: HERE })).toBe(true);
    expect(isFromThisSite({ origin: "https://other.example.com" })).toBe(false);
    expect(isFromThisSite({ origin: "null" })).toBe(false);
    expect(isFromThisSite({ origin: "" })).toBe(false);
  });

  it("opens a path or a web address after sign-in", () => {
    expect(pageToOpen("/study-library/courses")).toBe("/study-library/courses");
    expect(pageToOpen("dashboard")).toBe("dashboard");
    expect(pageToOpen("https://learn.example.com/home")).toBe("https://learn.example.com/home");
  });

  it("falls back to the dashboard for anything else", () => {
    for (const target of [undefined, null, "", "  ", 5, "javascript:void(0)", " javascript:void(0)", "data:text/html,x"]) {
      expect(pageToOpen(target)).toBe("/dashboard");
    }
  });

  it.each([
    "public/oauth-popup-handler.html",
    "src/routes/login/oauth/learner.tsx",
    "src/routes/login/oauth/modal-learner.tsx",
    "src/components/common/auth/login/forms/page/login-form.tsx",
  ])("%s hands the result to its own address, never to any page", (file) => {
    const source = readFileSync(resolve(process.cwd(), file), "utf8");
    const calls = source.split(/opener\.postMessage\(/).slice(1).map((rest) => rest.slice(0, 420));
    expect(calls.length).toBeGreaterThan(0);
    for (const call of calls) {
      const end = call.search(/\)\s*;/);
      const args = end > 0 ? call.slice(0, end) : call;
      expect(args).toContain("window.location.origin");
      expect(args).not.toMatch(/["']\*["']/);
    }
  });
});

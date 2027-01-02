// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { buildResponsiveCSS, styleElementText } from "./catalogue-style-engine";

describe("styleElementText", () => {
  it("cannot end the <style> element", () => {
    const css = buildResponsiveCSS('x"]{}</style><script>alert(1)</script><style>', {
      visibility: { mobile: false },
    });
    const out = styleElementText(css);
    expect(out).not.toMatch(/</);
    expect(out).not.toMatch(/<\/style/i);
    // Parsed as a page would be: one style element, no script.
    const doc = new DOMParser().parseFromString(`<style>${out}</style>`, "text/html");
    expect(doc.querySelectorAll("script")).toHaveLength(0);
    expect(doc.querySelectorAll("style")).toHaveLength(1);
  });

  it("leaves ordinary generated CSS unchanged", () => {
    const css = buildResponsiveCSS("hero-1", {
      minHeight: "80vh",
      visibility: { tablet: false },
      layout: { overlapTop: true },
    } as never);
    expect(css).toContain('[data-cid="hero-1"]');
    expect(styleElementText(css)).toBe(css);
  });
});

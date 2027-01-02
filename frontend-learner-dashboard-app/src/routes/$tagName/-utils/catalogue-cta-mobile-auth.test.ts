import { describe, expect, it } from "vitest";
import { mobileAuthInHeader } from "./catalogue-cta";

const site = (headerProps: Record<string, unknown>, pageHeaderProps?: Record<string, unknown>) => ({
  globalSettings: { layout: { header: { props: headerProps } } },
  pages: [
    { id: "home", route: "home", components: [] },
    { id: "about", route: "about", components: pageHeaderProps ? [{ type: "header", props: pageHeaderProps }] : [] },
  ],
});

describe("mobileAuthInHeader", () => {
  it("is off unless the header asks for it", () => {
    expect(mobileAuthInHeader(site({}))).toBe(false);
    expect(mobileAuthInHeader(site({ mobileAuthPlacement: "bar" }))).toBe(false);
    expect(mobileAuthInHeader(null)).toBe(false);
  });

  it('reads "header" from the global header', () => {
    expect(mobileAuthInHeader(site({ mobileAuthPlacement: "header" }))).toBe(true);
    expect(mobileAuthInHeader(site({ mobileAuthPlacement: "header" }), "about")).toBe(true);
  });

  it("a page's own header wins over the global one", () => {
    expect(mobileAuthInHeader(site({ mobileAuthPlacement: "header" }, { mobileAuthPlacement: "bar" }), "about")).toBe(false);
    expect(mobileAuthInHeader(site({}, { mobileAuthPlacement: "header" }), "about")).toBe(true);
  });
});

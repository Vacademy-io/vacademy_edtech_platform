import { describe, expect, it } from "vitest";
import { pickSitePageTemplate, resolveTemplate } from "./resolve-template";
import { BUILTIN_TEMPLATES } from "./builtin-templates";

describe("resolveTemplate", () => {
  it("returns null (standard page) when nothing is configured or the mode is default", () => {
    expect(resolveTemplate(null)).toBeNull();
    expect(resolveTemplate(undefined)).toBeNull();
    expect(resolveTemplate({ mode: "default" })).toBeNull();
  });

  it("returns the built-in design for a known id and null for an unknown one", () => {
    expect(resolveTemplate({ mode: "builtin", templateId: "classic-split" })).toBe(
      BUILTIN_TEMPLATES["classic-split"],
    );
    expect(resolveTemplate({ mode: "builtin", templateId: "nope" })).toBeNull();
    expect(resolveTemplate({ mode: "builtin" })).toBeNull();
  });

  it("moves a pasted page's <style> blocks into the css half", () => {
    const t = resolveTemplate({
      mode: "custom",
      customHtml: "<style>.a{color:red}</style><div class='a'>x</div>",
      customCss: ".b{color:blue}",
    });
    expect(t?.html).toBe("<div class='a'>x</div>");
    expect(t?.css).toContain(".a{color:red}");
    expect(t?.css).toContain(".b{color:blue}");
  });

  it("ignores an empty custom page and the not-yet-wired website mode", () => {
    expect(resolveTemplate({ mode: "custom", customHtml: "   " })).toBeNull();
    expect(resolveTemplate({ mode: "site", siteTag: "x", pageRoute: "y" })).toBeNull();
  });
});

describe("pickSitePageTemplate", () => {
  const pages = [
    { id: "home", route: "home", components: [{ type: "heroSection", props: {} }] },
    {
      id: "live",
      route: "live-class",
      components: [{ type: "htmlPage", enabled: true, props: { html: "<h1>{{session.title}}</h1>", css: ".a{}" } }],
    },
  ];

  it("finds an HTML page by route, ignoring slashes and case", () => {
    expect(pickSitePageTemplate(pages, "/Live-Class/")).toEqual({ html: "<h1>{{session.title}}</h1>", css: ".a{}" });
  });

  it("returns null for a missing page, a non-HTML page or a blank route", () => {
    expect(pickSitePageTemplate(pages, "nope")).toBeNull();
    expect(pickSitePageTemplate(pages, "home")).toBeNull();
    expect(pickSitePageTemplate(pages, "")).toBeNull();
    expect(pickSitePageTemplate(undefined, "live-class")).toBeNull();
  });

  it("skips a disabled HTML page", () => {
    const off = [{ route: "x", components: [{ type: "htmlPage", enabled: false, props: { html: "<p>a</p>" } }] }];
    expect(pickSitePageTemplate(off, "x")).toBeNull();
  });
});

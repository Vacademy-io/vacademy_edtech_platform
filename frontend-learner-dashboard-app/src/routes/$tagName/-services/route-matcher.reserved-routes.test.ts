import { beforeEach, describe, expect, it, vi } from "vitest";
import { RouteMatcher } from "./route-matcher";
import { registerAppRoutePaths } from "@/services/reserved-app-routes";

// Root-mounted host: catalogue "new" answers on "/" (the7cs.co.in setup).
let rootTag: string | null = "new";
vi.mock("@/services/domain-routing", () => ({
  getCachedRootCatalogueTag: () => rootTag,
}));

/**
 * A catalogue page named like one of the app's own routes can never be served
 * at "/<page>" on a root-mounted host — the static app route wins. The 7Cs
 * footer's "Privacy Policy" (page route `privacy-policy`) opened Vacademy's
 * privacy policy for exactly this reason. `privacy-policy` itself is now the
 * exception: that app route renders the root site's own page of that name.
 */
describe("RouteMatcher.pagePath on a root-mounted host", () => {
  beforeEach(() => {
    rootTag = "new";
    // Shape of Object.keys(router.routesByPath)
    registerAppRoutePaths(["/", "/privacy-policy/", "/courses/", "/login", "/$tagName/", "/$tagName/$pageSlug/"]);
  });

  it("drops the tag for ordinary pages", () => {
    expect(RouteMatcher.pagePath("new", "about")).toBe("/about");
    expect(RouteMatcher.pagePath("new", "home")).toBe("/");
    expect(RouteMatcher.pagePath("new", "/books/")).toBe("/books");
  });

  it("keeps the tag for a page the app would shadow", () => {
    expect(RouteMatcher.pagePath("new", "courses")).toBe("/new/courses");
    expect(RouteMatcher.pagePath("new", "Login")).toBe("/new/Login");
    expect(RouteMatcher.isReservedRootPage("new", "courses")).toBe(true);
  });

  it("gives a privacy-policy page the clean address (the app route serves the site's page)", () => {
    expect(RouteMatcher.pagePath("new", "privacy-policy")).toBe("/privacy-policy");
    expect(RouteMatcher.pagePath("new", "Privacy-Policy")).toBe("/Privacy-Policy");
    expect(RouteMatcher.isReservedRootPage("new", "privacy-policy")).toBe(false);
  });

  it("does not treat a route param as a reserved name", () => {
    expect(RouteMatcher.pagePath("new", "tagName")).toBe("/tagName");
  });

  it("leaves classic (non-root) catalogues untouched", () => {
    expect(RouteMatcher.pagePath("other", "courses")).toBe("/other/courses");
    expect(RouteMatcher.isReservedRootPage("other", "courses")).toBe(false);
    rootTag = null;
    expect(RouteMatcher.pagePath("new", "courses")).toBe("/new/courses");
    expect(RouteMatcher.isReservedRootPage("new", "courses")).toBe(false);
  });

  it("is a no-op until routes are registered", () => {
    registerAppRoutePaths([]);
    expect(RouteMatcher.pagePath("new", "courses")).toBe("/courses");
  });
});

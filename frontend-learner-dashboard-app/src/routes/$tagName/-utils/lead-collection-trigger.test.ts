import { afterEach, describe, expect, it } from "vitest";
import {
  hasSubmittedLeadForm,
  leadCourseButton,
  leadFormBlocksSitePages,
  leadFormUsesCourseOptions,
  leadFormShowOn,
  leadFormSubmittedKey,
  rememberLeadFormSubmitted,
} from "./lead-collection-trigger";

// An in-memory localStorage (Node's own global one is unset without --localstorage-file).
const memoryStorage = new Map<string, string>();
Object.defineProperty(globalThis, "localStorage", {
  configurable: true,
  value: {
    getItem: (k: string) => memoryStorage.get(k) ?? null,
    setItem: (k: string, v: string) => void memoryStorage.set(k, String(v)),
    removeItem: (k: string) => void memoryStorage.delete(k),
    clear: () => memoryStorage.clear(),
  },
});

describe("leadFormShowOn", () => {
  it("is 'course' or 'never' only when the site asks for it", () => {
    expect(leadFormShowOn({ showOn: "course" })).toBe("course");
    expect(leadFormShowOn({ showOn: "never" })).toBe("never");
  });

  it("keeps the old behaviour for every other site", () => {
    expect(leadFormShowOn(undefined)).toBe("site");
    expect(leadFormShowOn(null)).toBe("site");
    expect(leadFormShowOn({})).toBe("site");
    expect(leadFormShowOn({ showOn: "site" })).toBe("site");
    expect(leadFormShowOn({ showOn: "COURSE" })).toBe("site");
    expect(leadFormShowOn({ showOn: true })).toBe("site");
  });
});

describe("leadCourseButton", () => {
  it("is set only by a known value", () => {
    expect(leadCourseButton({ courseButton: "beforeBuy" })).toBe("beforeBuy");
    expect(leadCourseButton({ courseButton: "besideBuy" })).toBe("besideBuy");
  });

  it("is 'none' for every other site", () => {
    expect(leadCourseButton(undefined)).toBe("none");
    expect(leadCourseButton({})).toBe("none");
    expect(leadCourseButton({ courseButton: "none" })).toBe("none");
    expect(leadCourseButton({ courseButton: "BEFOREBUY" })).toBe("none");
  });
});

describe("leadFormBlocksSitePages", () => {
  it("keeps the old mandatory behaviour on a site without showOn", () => {
    expect(leadFormBlocksSitePages({ mandatory: true })).toBe(true);
    expect(leadFormBlocksSitePages({ mandatory: true, showOn: "site" })).toBe(true);
    expect(leadFormBlocksSitePages({ mandatory: false })).toBe(false);
  });

  it("never holds a visitor on the site pages with 'course' or 'never'", () => {
    expect(leadFormBlocksSitePages({ mandatory: true, showOn: "course" })).toBe(false);
    expect(leadFormBlocksSitePages({ mandatory: true, showOn: "never" })).toBe(false);
  });
});

describe("leadFormUsesCourseOptions", () => {
  it("is off for an old site", () => {
    expect(leadFormUsesCourseOptions({})).toBe(false);
    expect(leadFormUsesCourseOptions({ showOn: "site", courseButton: "none" })).toBe(false);
  });

  it("is on with either new option", () => {
    expect(leadFormUsesCourseOptions({ showOn: "course" })).toBe(true);
    expect(leadFormUsesCourseOptions({ courseButton: "beforeBuy" })).toBe(true);
  });
});

describe("submitted flag", () => {
  afterEach(() => localStorage.clear());

  it("uses the key the catalogue pages already read", () => {
    expect(leadFormSubmittedKey("inst-1", "certifications")).toBe(
      "leadCollectionSubmitted_inst-1_certifications",
    );
  });

  it("is remembered per site", () => {
    expect(hasSubmittedLeadForm("inst-1", "certifications")).toBe(false);
    rememberLeadFormSubmitted("inst-1", "certifications");
    expect(hasSubmittedLeadForm("inst-1", "certifications")).toBe(true);
    expect(localStorage.getItem("leadCollectionSubmitted_inst-1_certifications")).toBe("true");
    expect(hasSubmittedLeadForm("inst-1", "store")).toBe(false);
  });
});

import { afterEach, describe, expect, it } from "vitest";
import {
  hasSubmittedLeadForm,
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
  it("is 'course' only when the site asks for it", () => {
    expect(leadFormShowOn({ showOn: "course" })).toBe("course");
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

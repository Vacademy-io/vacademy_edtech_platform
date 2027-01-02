// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { cashfreePhoneProblem } from "./cashfree-payment";

describe("cashfreePhoneProblem (same rules as the backend's sanitizePhone)", () => {
  it("says missing for no phone at all", () => {
    expect(cashfreePhoneProblem(undefined)).toBe("missing");
    expect(cashfreePhoneProblem(null)).toBe("missing");
    expect(cashfreePhoneProblem("   ")).toBe("missing");
  });

  it("accepts the shapes Cashfree takes", () => {
    expect(cashfreePhoneProblem("9876543210")).toBeNull();
    expect(cashfreePhoneProblem("09876543210")).toBeNull();
    expect(cashfreePhoneProblem("919876543210")).toBeNull();
    expect(cashfreePhoneProblem("+91 98765 43210")).toBeNull();
    expect(cashfreePhoneProblem("+971 56 830 6620")).toBeNull();
  });

  it("says invalid for numbers the backend would drop", () => {
    expect(cashfreePhoneProblem("323")).toBe("invalid");
    expect(cashfreePhoneProblem("+9876543210")).toBe("invalid");
    expect(cashfreePhoneProblem("98765432101234")).toBe("invalid");
  });
});

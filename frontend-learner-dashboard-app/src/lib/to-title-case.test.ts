import { describe, expect, it } from "vitest";
import { toTitleCase } from "./utils";

describe("toTitleCase", () => {
  it("leaves text a person wrote in mixed case as written", () => {
    expect(toTitleCase("Chapter at a Glance")).toBe("Chapter at a Glance");
    expect(toTitleCase("ICD-10 and DSM-IV-TR")).toBe("ICD-10 and DSM-IV-TR");
  });
  it("still converts single-case and enum-style values", () => {
    expect(toTitleCase("live_session")).toBe("Live Session");
    expect(toTitleCase("IN_PROGRESS")).toBe("IN PROGRESS");
    expect(toTitleCase("chapter one")).toBe("Chapter One");
  });
});

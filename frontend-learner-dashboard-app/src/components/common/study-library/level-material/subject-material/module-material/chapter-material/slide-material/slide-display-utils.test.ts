/**
 * @vitest-environment jsdom
 */
import { describe, expect, it } from "vitest";
import { humanizeTitle } from "./slide-display-utils";

describe("humanizeTitle", () => {
  it("keeps a mixed-case title exactly as the author wrote it", () => {
    expect(humanizeTitle("Chapter at a Glance")).toBe("Chapter at a Glance");
    expect(humanizeTitle("Extra Edge: ICD-10 and DSM-IV-TR")).toBe("Extra Edge: ICD-10 and DSM-IV-TR");
  });
  it("still tidies shouted and all-lowercase titles", () => {
    expect(humanizeTitle("INTRODUCTION")).not.toBe("INTRODUCTION");
    expect(humanizeTitle("cell division")).not.toBe("cell division");
  });
});
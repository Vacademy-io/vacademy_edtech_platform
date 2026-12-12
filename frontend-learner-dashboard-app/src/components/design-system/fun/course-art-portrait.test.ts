import { describe, expect, it } from "vitest";
import { isPortraitImage } from "./CourseArt";

describe("isPortraitImage", () => {
  it("is true only for a picture clearly taller than wide", () => {
    expect(isPortraitImage({ naturalWidth: 600, naturalHeight: 900 })).toBe(true);
    expect(isPortraitImage({ naturalWidth: 900, naturalHeight: 600 })).toBe(false);
    expect(isPortraitImage({ naturalWidth: 600, naturalHeight: 620 })).toBe(false);
    expect(isPortraitImage({ naturalWidth: 0, naturalHeight: 0 })).toBe(false);
  });
});

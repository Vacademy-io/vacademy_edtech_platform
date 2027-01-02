import { describe, expect, it } from "vitest";
import { celebrationSkinFor } from "./play-celebration";

describe("celebrationSkinFor", () => {
  it("is Play only with the colour layer on", () => {
    expect(celebrationSkinFor({ play: true, vivid: true })).toBe("play");
  });

  it("is Cleaner Play on the shared look without it, which celebrates quietly", () => {
    expect(celebrationSkinFor({ play: true, vivid: false })).toBe("cleanerPlay");
  });

  it("keeps a screen still wearing the old Cleaner Play class as Cleaner Play", () => {
    expect(celebrationSkinFor({ play: false, vivid: false, legacyCleanerPlay: true })).toBe("cleanerPlay");
  });

  it("is neither on any other skin", () => {
    expect(celebrationSkinFor({ play: false, vivid: false })).toBe("other");
    expect(celebrationSkinFor({ play: false, vivid: true })).toBe("other");
  });
});

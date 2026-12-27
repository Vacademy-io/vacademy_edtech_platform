import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { isPhoto, PHOTO_MAX_BYTES, PhotoStore } from "./photos";

vi.mock("@/lib/proctoring/face-detector", () => ({ createFaceCounter: vi.fn() }));

const jpeg = (size = 400) => {
  const bytes = new Uint8Array(size);
  bytes.set([0xff, 0xd8, 0xff]);
  return bytes;
};

describe("the learners' photos on an assistant's device", () => {
  let made: number;
  const gone: string[] = [];
  beforeEach(() => {
    made = 0;
    gone.length = 0;
    vi.stubGlobal("URL", { createObjectURL: () => `blob:${(made += 1)}`, revokeObjectURL: (url: string) => void gone.push(url) });
  });
  afterEach(() => vi.unstubAllGlobals());

  it("takes only a small JPEG", () => {
    expect(isPhoto(jpeg())).toBe(true);
    expect(isPhoto(jpeg(PHOTO_MAX_BYTES + 1))).toBe(false);
    expect(isPhoto(jpeg(50))).toBe(false);
    expect(isPhoto(new TextEncoder().encode("<svg onload=alert(1)>".repeat(20)))).toBe(false);
  });

  it("keeps the newest of each learner, tells only who shows it, and lets the old one go", () => {
    const store = new PhotoStore();
    const [amit, bela] = [vi.fn(), vi.fn()];
    const stop = store.subscribe("u_amit", amit);
    store.subscribe("u_bela", bela);
    store.put("u_amit", jpeg(), 1_000);
    store.put("u_amit", jpeg(), 2_000); // faster than any device of ours sends them
    expect(store.get("u_amit")).toEqual({ url: "blob:1", at: 1_000 });
    store.put("u_amit", jpeg(), 21_000);
    expect(store.get("u_amit")).toEqual({ url: "blob:2", at: 21_000 });
    expect(gone).toEqual(["blob:1"]);
    expect([amit.mock.calls.length, bela.mock.calls.length]).toEqual([2, 0]);
    store.put("u_bela", jpeg(), 30_000);
    store.clear(25_000);
    expect([store.get("u_amit"), store.get("u_bela")?.url]).toEqual([null, "blob:3"]);
    stop();
    store.put("u_amit", jpeg(), 40_000);
    expect(amit).toHaveBeenCalledTimes(3);
    store.clear();
    expect([store.get("u_amit"), store.get("u_bela")]).toEqual([null, null]);
    expect(gone).toHaveLength(4);
  });
});

import { describe, expect, it } from "vitest";
import { hslChannelsToHex } from "@/lib/colour/contrast";
import { playBrandColours, playLineColours, playVividColours } from "./brand-colours";
import { PLAY_BRAND_VARS, PLAY_VIVID_VARS, applyPlayBrandVars } from "./use-play-skin-runtime";

/** Just enough of <html> for applyPlayBrandVars: a style it can read, set and clear. */
function fakeRoot() {
  const vars = new Map<string, string>();
  const style = {
    getPropertyValue: (name: string) => vars.get(name) ?? "",
    setProperty: (name: string, value: string) => {
      vars.set(name, value);
    },
    removeProperty: (name: string) => {
      vars.delete(name);
      return "";
    },
  };
  return { root: { style } as unknown as HTMLElement, vars };
}

const sorted = (names: Iterable<string>) => [...names].sort();

/** What institutes hand over as --primary-500: a teal, an orange, a navy, a pale yellow. */
const BRANDS = ["168 50% 48%", "24 85% 54%", "215 68% 14%", "50 100% 50%"];

describe("applyPlayBrandVars", () => {
  it.each(BRANDS)("%s: Cleaner Play is given the brand shades and nothing else", (channels: string) => {
    const { root, vars } = fakeRoot();
    applyPlayBrandVars(root, channels, false);

    const brand = playBrandColours(hslChannelsToHex(channels))!;
    const lines = playLineColours(brand)!;
    expect(sorted(vars.keys())).toEqual(sorted(PLAY_BRAND_VARS));
    expect(vars.get("--play-brand")).toBe(brand.fill);
    expect(vars.get("--play-brand-fg")).toBe(brand.fg);
    expect(vars.get("--play-brand-deep")).toBe(brand.deep);
    expect(vars.get("--play-brand-ink")).toBe(brand.ink);
    expect(vars.get("--play-brand-soft")).toBe(brand.soft);
    expect(vars.get("--play-brand-tint")).toBe(brand.tint);
    expect(vars.get("--play-line")).toBe(lines.line);
    expect(vars.get("--play-line-deep")).toBe(lines.lineDeep);
  });

  it.each(BRANDS)("%s: Play proper adds its own shades, its brand text and its card line", (channels: string) => {
    const { root, vars } = fakeRoot();
    applyPlayBrandVars(root, channels, true);

    const more = playVividColours(hslChannelsToHex(channels))!;
    expect(sorted(vars.keys())).toEqual(sorted([...PLAY_BRAND_VARS, ...PLAY_VIVID_VARS]));
    expect(vars.get("--play-brand-ink")).toBe(more.ink);
    expect(vars.get("--play-line")).toBe(more.line);
    expect(vars.get("--play-line-deep")).toBe(more.lineDeep);
    expect(vars.get("--play-brand-wash")).toBe(more.wash);
    expect(vars.get("--play-pop")).toBe(more.pop);
    expect(vars.get("--play-pop-fg")).toBe(more.popFg);
  });

  // A learner's institute moves from Play to Cleaner Play while the app is
  // open (or a preview flips the skin): nothing of the colour layer may stay.
  it.each(BRANDS)("%s: going from Play to Cleaner Play leaves exactly Cleaner Play's shades", (channels: string) => {
    const { root, vars } = fakeRoot();
    applyPlayBrandVars(root, channels, true);
    applyPlayBrandVars(root, channels, false);

    const fresh = fakeRoot();
    applyPlayBrandVars(fresh.root, channels, false);
    for (const name of PLAY_VIVID_VARS) expect(vars.has(name)).toBe(false);
    expect(Object.fromEntries(vars)).toEqual(Object.fromEntries(fresh.vars));
  });

  it("leaving the Play family clears every shade it wrote", () => {
    const { root, vars } = fakeRoot();
    applyPlayBrandVars(root, BRANDS[0]!, true);
    applyPlayBrandVars(root, null, false);
    expect(vars.size).toBe(0);
  });
});

import { describe, expect, it } from "vitest";
import { contrastRatio, hslChannelsToHex } from "@/lib/colour/contrast";
import {
  PLAY_FALLBACK_BRAND,
  PLAY_FILL_CONTRAST,
  PLAY_INK_CONTRAST,
  playBrandColours,
  playLineColours,
  playVividColours,
} from "./brand-colours";

const WHITE = "#ffffff"; // design-lint-ignore: test data

/** Brands institutes really pick: mid tones, a light teal, pale ones, dark ones. */
const BRANDS = [
  "#3db89f", "#ed7424", "#2563eb", "#e11d48", "#7c3aed", "#0f8b8d", "#f59e0b", // design-lint-ignore: test data
  "#ffd600", "#a3e635", "#38bdf8", "#0b1f3a", "#7f1d1d", "#14532d", "#1f2937", // design-lint-ignore: test data
];
/** Brands with no colour of their own (true greys): Play keeps its green. */
const NEUTRALS = ["#000000", "#ffffff", "#6b7280", "#3c3c3c", "#e5e5e5"]; // design-lint-ignore: test data

describe("playBrandColours", () => {
  it.each([...BRANDS, ...NEUTRALS])("%s: every pairing Play draws is readable", (brand: string) => {
    const c = playBrandColours(brand)!;
    // The button's label on the button.
    expect(contrastRatio(c.fg, c.fill)).toBeGreaterThanOrEqual(PLAY_FILL_CONTRAST);
    // Brand-coloured text on white and on the wash.
    expect(contrastRatio(c.ink, WHITE)).toBeGreaterThanOrEqual(PLAY_INK_CONTRAST);
    expect(contrastRatio(c.ink, c.soft)).toBeGreaterThanOrEqual(PLAY_INK_CONTRAST);
    // The lip is darker than the button it sits under.
    expect(contrastRatio(c.deep, WHITE)).toBeGreaterThan(contrastRatio(c.fill, WHITE));
    // The washes get lighter in order: tint, then soft.
    expect(contrastRatio(c.tint, WHITE)).toBeGreaterThan(contrastRatio(c.soft, WHITE));
  });

  it("keeps a brand that already carries a white label exactly as it is", () => {
    expect(playBrandColours("#2563EB")!.fill).toBe("#2563eb"); // design-lint-ignore: test data
    expect(playBrandColours("#0b1f3a")!.fg).toBe(WHITE); // design-lint-ignore: test data
  });

  it("deepens a light teal only a little, in its own hue", () => {
    const c = playBrandColours("#3db89f")!; // design-lint-ignore: test data
    expect(c.fg).toBe(WHITE);
    expect(c.fill).not.toBe("#3db89f"); // design-lint-ignore: test data
    // Still a teal: green stays the strongest channel, red the weakest.
    const [r, g, b] = [1, 3, 5].map((i) => parseInt(c.fill.slice(i, i + 2), 16)) as [number, number, number];
    expect(g).toBeGreaterThan(b);
    expect(b).toBeGreaterThan(r);
  });

  it("puts a dark label on a pale brand instead of muddying it", () => {
    const c = playBrandColours("#ffd600")!; // design-lint-ignore: test data
    expect(c.fill).toBe("#ffd600"); // design-lint-ignore: test data
    expect(c.fg).not.toBe(WHITE);
  });

  it.each(NEUTRALS)("%s has no colour, so Play keeps its green", (brand: string) => {
    expect(playBrandColours(brand)).toEqual(playBrandColours(PLAY_FALLBACK_BRAND));
  });

  it("reads the channels the theme provider writes", () => {
    expect(playBrandColours(hslChannelsToHex("168 50% 48%"))).not.toBeNull();
  });

  it("is null with no readable brand", () => {
    expect(playBrandColours(null)).toBeNull();
    expect(playBrandColours("nope")).toBeNull();
    expect(playLineColours(null)).toBeNull();
  });

  it("draws the card line as a light neutral with a little of the brand", () => {
    const lines = playLineColours(playBrandColours("#3db89f"))!; // design-lint-ignore: test data
    expect(contrastRatio(lines.line, WHITE)).toBeLessThan(1.5);
    expect(contrastRatio(lines.lineDeep, WHITE)).toBeGreaterThan(contrastRatio(lines.line, WHITE));
  });
});

describe("playVividColours (Play proper's colour layer)", () => {
  const GOLD = "#ffc800"; // design-lint-ignore: test data
  const DARK = "#1f2933"; // design-lint-ignore: test data

  it.each([...BRANDS, ...NEUTRALS])("%s: every pairing the colour layer draws is readable", (brand: string) => {
    const c = playBrandColours(brand)!;
    const v = playVividColours(brand)!;
    // Brand-coloured text on the tinted card, and so on white.
    expect(contrastRatio(v.ink, v.wash)).toBeGreaterThanOrEqual(PLAY_INK_CONTRAST);
    expect(contrastRatio(v.ink, WHITE)).toBeGreaterThanOrEqual(PLAY_INK_CONTRAST);
    // The hero's button: its label on it, the play icon on its chip.
    expect(contrastRatio(v.popFg, v.pop)).toBeGreaterThanOrEqual(PLAY_INK_CONTRAST);
    expect(contrastRatio(v.popChipFg, v.popChip)).toBeGreaterThanOrEqual(PLAY_FILL_CONTRAST);
    // The button stands out on the filled hero.
    expect(contrastRatio(v.pop, c.fill)).toBeGreaterThanOrEqual(1.5);
    // A tinted card deepens in order: surface, edge, lip. So does a white card's line.
    expect(contrastRatio(v.edge, WHITE)).toBeGreaterThan(contrastRatio(v.wash, WHITE));
    expect(contrastRatio(v.lip, WHITE)).toBeGreaterThan(contrastRatio(v.edge, WHITE));
    expect(contrastRatio(v.lineDeep, WHITE)).toBeGreaterThan(contrastRatio(v.line, WHITE));
  });

  it.each(["#3db89f", "#2563eb", "#7c3aed", "#0b1f3a"])("%s: a gold button on the hero", (brand: string) => { // design-lint-ignore: test data
    expect(playVividColours(brand)!.pop).toBe(GOLD);
  });

  it.each(["#ed7424", "#f59e0b"])("%s: gold would sink into the hero, so the button is white", (brand: string) => { // design-lint-ignore: test data
    const v = playVividColours(brand)!;
    expect(v.pop).toBe(WHITE);
    expect(v.popFg).toBe(v.ink);
    // Its chip is the hero's own colour.
    expect(v.popChip).toBe(playBrandColours(brand)!.fill);
  });

  it.each(["#ffd600", "#a3e635"])("%s: a pale hero carries a dark button", (brand: string) => { // design-lint-ignore: test data
    const v = playVividColours(brand)!;
    expect(v.pop).toBe(DARK);
    expect(v.popFg).toBe(WHITE);
  });

  it.each(NEUTRALS)("%s has no colour, so the layer is built on Play's green", (brand: string) => {
    expect(playVividColours(brand)).toEqual(playVividColours(PLAY_FALLBACK_BRAND));
  });

  it("is null with no readable brand", () => {
    expect(playVividColours(null)).toBeNull();
    expect(playVividColours("nope")).toBeNull();
  });
});

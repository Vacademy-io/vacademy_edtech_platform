import { contrastRatio, hexToRgb, mixHex, rgbToHex, type Rgb } from "@/lib/colour/contrast";

/**
 * The institute's brand as the Play skin draws with it.
 *
 * Play used to paint its main button a fixed green and its hero a fixed cream,
 * whatever the institute's colour was, so a teal school got a teal sidebar next
 * to a green button on a yellow band. These six shades put the school's own
 * colour on those surfaces, and keep every pairing readable:
 *
 *   fill  the filled button and the active state. The brand itself when white
 *         reads on it at 3:1 (large bold labels); deepened in its own hue when
 *         it is a little short; kept as it is with dark text when it is pale.
 *   fg    the label on `fill`: white, or dark ink on a pale brand.
 *   deep  the lip under a filled button.
 *   ink   brand-coloured text and icons on white and on `soft`, at 4.5:1.
 *   soft  the lightest wash (hero ground, active nav row).
 *   tint  one step deeper (shapes on the wash, progress tracks).
 *
 * A brand with almost no colour (grey, black, white) has nothing to tint with,
 * so Play keeps its own green there, as it did before.
 */
const WHITE = "#ffffff"; // design-lint-ignore: mixing target
const DARK_TEXT = "#1f2933"; // design-lint-ignore: label on a pale brand
/** Play's own green, used when the brand has no colour of its own. */
export const PLAY_FALLBACK_BRAND = "#58cc02"; // design-lint-ignore: mirrors --play-c-success

/** White on the filled button reads at least this (WCAG large text / UI parts). */
export const PLAY_FILL_CONTRAST = 3;
/** Brand-coloured text on white or on the wash reads at least this. */
export const PLAY_INK_CONTRAST = 4.5;
/** Below this saturation a brand is treated as having no colour. */
const NEUTRAL_SATURATION = 0.14;
/** A brand may lose at most this much lightness to carry a white label. */
const MAX_FILL_DARKEN = 0.14;
const SOFT_TOWARD_WHITE = 0.9;
const TINT_TOWARD_WHITE = 0.76;
const LIP_DARKEN = 0.1;

export interface PlayBrandColours {
  fill: string;
  fg: string;
  deep: string;
  ink: string;
  soft: string;
  tint: string;
}

type Hsl = [number, number, number];

function rgbToHsl([r8, g8, b8]: Rgb): Hsl {
  const r = r8 / 255;
  const g = g8 / 255;
  const b = b8 / 255;
  const max = Math.max(r, g, b);
  const min = Math.min(r, g, b);
  const delta = max - min;
  const lightness = (max + min) / 2;
  if (delta === 0) return [0, 0, lightness];
  const saturation = delta / (1 - Math.abs(2 * lightness - 1));
  const hue = max === r ? ((g - b) / delta) % 6 : max === g ? (b - r) / delta + 2 : (r - g) / delta + 4;
  return [(hue * 60 + 360) % 360, saturation, lightness];
}

function hslToHex([hue, saturation, lightness]: Hsl): string {
  const h = hue / 60;
  const chroma = (1 - Math.abs(2 * lightness - 1)) * saturation;
  const x = chroma * (1 - Math.abs((h % 2) - 1));
  const m = lightness - chroma / 2;
  const table: Rgb[] = [
    [chroma, x, 0],
    [x, chroma, 0],
    [0, chroma, x],
    [0, x, chroma],
    [x, 0, chroma],
    [chroma, 0, x],
  ];
  const [r, g, b] = table[Math.floor(h) % 6]!;
  return rgbToHex([(r + m) * 255, (g + m) * 255, (b + m) * 255]);
}

/** The colour with its lightness lowered by `amount` (0..1), hue and saturation kept. */
function darker(hsl: Hsl, amount: number): string {
  return hslToHex([hsl[0], hsl[1], Math.max(0, hsl[2] - amount)]);
}

/** The first shade, darkening in 1% steps, that reads at `target` against `ground`. */
function darkenUntil(hsl: Hsl, ground: string, target: number, limit: number): { hex: string; amount: number } {
  for (let amount = 0; amount <= limit + 1e-9; amount += 0.01) {
    const hex = darker(hsl, amount);
    if (contrastRatio(hex, ground) >= target) return { hex, amount };
  }
  return { hex: darker(hsl, limit), amount: limit };
}

export function playBrandColours(brandHex: string | null | undefined): PlayBrandColours | null {
  const brandRgb = hexToRgb(brandHex);
  if (!brandRgb) return null;
  const neutral = rgbToHsl(brandRgb)[1] < NEUTRAL_SATURATION;
  const base = neutral ? PLAY_FALLBACK_BRAND : rgbToHex(brandRgb);
  const hsl = rgbToHsl(hexToRgb(base)!);

  const soft = mixHex(base, WHITE, SOFT_TOWARD_WHITE)!;
  const tint = mixHex(base, WHITE, TINT_TOWARD_WHITE)!;

  // The filled button: white label when the brand can carry it without losing
  // its character, a dark label on a pale brand (yellow, lime, sky).
  const filled = darkenUntil(hsl, WHITE, PLAY_FILL_CONTRAST, MAX_FILL_DARKEN);
  const carriesWhite = contrastRatio(filled.hex, WHITE) >= PLAY_FILL_CONTRAST;
  const fill = carriesWhite ? filled.hex : base;
  const fg = carriesWhite ? WHITE : DARK_TEXT;
  const deep = darker(rgbToHsl(hexToRgb(fill)!), LIP_DARKEN);

  // Text in the brand's hue: as dark as the wash needs, which also covers white.
  const ink = darkenUntil(hsl, soft, PLAY_INK_CONTRAST, 1).hex;

  return { fill, fg, deep, ink, soft, tint };
}

/** The hairline and lip of Play's white cards: a cool neutral carrying a little of the brand. */
const LINE_NEUTRAL = "#e4e7ec"; // design-lint-ignore: mixing target
const LINE_DEEP_NEUTRAL = "#d3d8e0"; // design-lint-ignore: mixing target
const LINE_BRAND_SHARE = 0.1;

export function playLineColours(brand: PlayBrandColours | null): { line: string; lineDeep: string } | null {
  if (!brand) return null;
  return {
    line: mixHex(LINE_NEUTRAL, brand.fill, LINE_BRAND_SHARE)!,
    lineDeep: mixHex(LINE_DEEP_NEUTRAL, brand.fill, LINE_BRAND_SHARE)!,
  };
}

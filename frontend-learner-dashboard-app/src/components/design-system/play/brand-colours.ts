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

/** The colour Play draws with: the brand, or Play's green for a brand with no colour. */
function playBase(brandHex: string | null | undefined): string | null {
  const brandRgb = hexToRgb(brandHex);
  if (!brandRgb) return null;
  const neutral = rgbToHsl(brandRgb)[1] < NEUTRAL_SATURATION;
  return neutral ? PLAY_FALLBACK_BRAND : rgbToHex(brandRgb);
}

export function playBrandColours(brandHex: string | null | undefined): PlayBrandColours | null {
  const base = playBase(brandHex);
  if (!base) return null;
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

/* ── Play proper (the vivid skin) ────────────────────────────────────────
   Cleaner Play stops at the shades above. Play paints with the brand more
   boldly: a filled hero, cards tinted in the brand's hue with a coloured edge
   and lip, and the same edge on every white card. These are the extra shades
   that takes, worked out so every pairing stays readable for any brand. */

const POP_GOLD = "#ffc800"; // design-lint-ignore: mirrors --play-c-gold
const POP_GOLD_DEEP = "#d9a600"; // design-lint-ignore: the gold button's lip
const POP_GOLD_LABEL = "#4a3900"; // design-lint-ignore: label on the gold button
const POP_GOLD_ICON = "#836700"; // design-lint-ignore: mirrors the sun tone's ink
const POP_DARK = "#1f2933"; // design-lint-ignore: the button on a pale hero
const POP_DARK_DEEP = "#0c1116"; // design-lint-ignore: its lip
const WASH_TOWARD_WHITE = 0.86;
const EDGE_TOWARD_WHITE = 0.63;
const LIP_TOWARD_WHITE = 0.45;
const LINE_TOWARD_WHITE = 0.7;
const LINE_DEEP_TOWARD_WHITE = 0.54;
/** Gold stands out on the hero only if it is this much lighter or darker than it… */
const POP_MIN_CONTRAST = 1.5;
/** …and this many degrees of hue away from it (an orange hero would swallow it). */
const POP_MIN_HUE_GAP = 30;

export interface PlayVividColours {
  /** A card tinted in the brand's hue: its surface, its 1px edge, the lip under it. */
  wash: string;
  edge: string;
  lip: string;
  /** Brand-coloured text, dark enough for `wash` (and so for white and `soft`). */
  ink: string;
  /** The hairline and the lip of every white card: the brand's hue, not a grey. */
  line: string;
  lineDeep: string;
  /** The one button that stands ON the filled hero, its label and its lip… */
  pop: string;
  popFg: string;
  popDeep: string;
  /** …and the round chip inside it that holds the play icon. */
  popChip: string;
  popChipFg: string;
}

const hueGap = (a: number, b: number) => {
  const gap = Math.abs(a - b) % 360;
  return gap > 180 ? 360 - gap : gap;
};

export function playVividColours(brandHex: string | null | undefined): PlayVividColours | null {
  const base = playBase(brandHex);
  const brand = playBrandColours(brandHex);
  if (!base || !brand) return null;
  const hsl = rgbToHsl(hexToRgb(base)!);

  const wash = mixHex(base, WHITE, WASH_TOWARD_WHITE)!;
  const tints = {
    wash,
    edge: mixHex(base, WHITE, EDGE_TOWARD_WHITE)!,
    lip: mixHex(base, WHITE, LIP_TOWARD_WHITE)!,
    ink: darkenUntil(hsl, wash, PLAY_INK_CONTRAST, 1).hex,
    line: mixHex(base, WHITE, LINE_TOWARD_WHITE)!,
    lineDeep: mixHex(base, WHITE, LINE_DEEP_TOWARD_WHITE)!,
  };

  // The hero is filled with `fill`. Its button has to stand out on that:
  // a dark button on a pale hero (yellow, sky), gold where gold shows up,
  // and white on a hero gold would sink into (orange, amber).
  if (brand.fg !== WHITE) {
    return { ...tints, pop: POP_DARK, popFg: WHITE, popDeep: POP_DARK_DEEP, popChip: WHITE, popChipFg: POP_DARK };
  }
  const goldHue = rgbToHsl(hexToRgb(POP_GOLD)!)[0];
  const fillHue = rgbToHsl(hexToRgb(brand.fill)!)[0];
  const goldShows =
    contrastRatio(POP_GOLD, brand.fill) >= POP_MIN_CONTRAST && hueGap(goldHue, fillHue) >= POP_MIN_HUE_GAP;
  if (goldShows) {
    return {
      ...tints,
      pop: POP_GOLD,
      popFg: POP_GOLD_LABEL,
      popDeep: POP_GOLD_DEEP,
      popChip: WHITE,
      popChipFg: POP_GOLD_ICON,
    };
  }
  return { ...tints, pop: WHITE, popFg: tints.ink, popDeep: brand.deep, popChip: brand.fill, popChipFg: brand.fg };
}

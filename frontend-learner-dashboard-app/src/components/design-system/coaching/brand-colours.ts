import { contrastRatio, hexToRgb, mixHex, readableBrand, rgbToHex, type Rgb } from "@/lib/colour/contrast";

/**
 * The institute's brand as the Coaching skin draws with it. The skin is white
 * and flat, so the colour carries three jobs only:
 *
 *   header         the dark band at the top of the home: a deep ink with the
 *                  brand's hue in it (navy for an orange or yellow brand),
 *                  always dark enough for white text.
 *   headerRaised   a chip or button standing on that band.
 *   headerAccent   the progress bar on that band: the brand, lightened until
 *                  it is seen against it.
 *   ink            brand-coloured text and icons (the open tab, the code chip,
 *                  the initials) on white and on `soft`, at 4.5:1.
 *   soft, tint     the two washes behind them.
 */
const WHITE = "#ffffff"; // design-lint-ignore: mixing target
const NIGHT = "#0b1020"; // design-lint-ignore: what the header is mixed toward

const NAVY = "#18213f"; // design-lint-ignore: the header of a warm brand

/**
 * Orange and yellow have no dark of their own: mixed down they turn brown. Such
 * a brand gets a navy header, where its own colour stands out as the accent.
 */
const WARM_HUES: readonly [number, number] = [14, 75];

/** White text on the header reads at least this (it is far above it for every brand). */
export const COACH_HEADER_CONTRAST = 11;
/** Brand-coloured text on white or on `soft` reads at least this. */
export const COACH_INK_CONTRAST = 4.5;
/** The progress bar against the header (a UI part). */
export const COACH_ACCENT_CONTRAST = 3;

export interface CoachingBrandColours {
  header: string;
  headerRaised: string;
  headerAccent: string;
  ink: string;
  soft: string;
  tint: string;
}

/** `from` moved toward `to` in 2% steps from `start` until `ok`, or all the way. */
function mixUntil(from: string, to: string, start: number, ok: (hex: string) => boolean): string {
  for (let t = start; t < 1; t += 0.02) {
    const hex = mixHex(from, to, t)!;
    if (ok(hex)) return hex;
  }
  return to;
}

function isWarm([r, g, b]: Rgb): boolean {
  const max = Math.max(r, g, b);
  const spread = max - Math.min(r, g, b);
  // Orange to yellow is red on top and blue at the bottom; a greyish brand has no hue to speak of.
  if (spread < 0.12 * 255 || b !== Math.min(r, g, b)) return false;
  const hue = max === r ? (60 * (g - b)) / spread : 60 * (2 + (b - r) / spread);
  return hue >= WARM_HUES[0] && hue <= WARM_HUES[1];
}

export function coachingBrandColours(brandHex: string | null | undefined): CoachingBrandColours | null {
  const rgb = hexToRgb(brandHex);
  if (!rgb) return null;
  const brand = rgbToHex(rgb);

  const header = isWarm(rgb)
    ? NAVY
    : mixUntil(brand, NIGHT, 0.74, (hex) => contrastRatio(hex, WHITE) >= COACH_HEADER_CONTRAST);
  const headerRaised = mixHex(header, WHITE, 0.12)!;
  const headerAccent = mixUntil(brand, WHITE, 0, (hex) => contrastRatio(hex, headerRaised) >= COACH_ACCENT_CONTRAST);
  const soft = mixHex(brand, WHITE, 0.9)!;
  const tint = mixHex(brand, WHITE, 0.78)!;
  const ink = readableBrand(brand, soft, COACH_INK_CONTRAST);

  return { header, headerRaised, headerAccent, ink, soft, tint };
}

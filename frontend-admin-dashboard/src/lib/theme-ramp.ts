import convert from 'color-convert';

/**
 * Shade-ramp math shared by every brand-color path (preset, custom hex,
 * secondary/tertiary overrides, nav tints) in both learner and admin.
 *
 * A shade is the base color mixed toward white — a real tint. The previous
 * formula instead kept the hue and *raised* saturation as lightness rose
 * (`min(s + 40, 100)` / `min(l + 45, 96)`). That reads fine for the stock
 * presets, which are all mid-tone (orange S85 L54, blue S79 L51), but it
 * broke exactly where institute brand colors live — its "-50" tint of a
 * maroon came out hot pink, of a navy came out periwinkle, of a teal came
 * out neon, and of a charcoal grey came out PINK (a grey's hue is 0 = red,
 * and the formula saturates it).
 *
 * Mid-tone colors land in nearly the same place under either curve, so the
 * switch costs institutes on the stock presets nothing visible while making
 * dark, saturated, and neutral brand colors usable at all.
 */

export type Shade = '50' | '100' | '200' | '300' | '400' | '500';

/** How far each shade is mixed toward white. 500 is the base color itself. */
const TINT_FRACTION: Record<Exclude<Shade, '500'>, number> = {
  '400': 0.24,
  '300': 0.48,
  '200': 0.68,
  '100': 0.84,
  '50': 0.92,
};

export const SHADES: Shade[] = ['50', '100', '200', '300', '400', '500'];

const wrapHue = (deg: number) => ((deg % 360) + 360) % 360;
const clamp = (n: number, min = 0, max = 100) => Math.max(min, Math.min(n, max));

/** Base HSL -> every shade as an HSL triplet. */
export function rampFromHsl(
  hue: number,
  sat: number,
  light: number
): Record<Shade, [number, number, number]> {
  const base: [number, number, number] = [wrapHue(hue), clamp(sat), clamp(light)];
  const [r, g, b] = convert.hsl.rgb(base);
  const tint = (f: number): [number, number, number] =>
    convert.rgb.hsl([
      Math.round(r + (255 - r) * f),
      Math.round(g + (255 - g) * f),
      Math.round(b + (255 - b) * f),
    ]);

  return {
    '500': base,
    '400': tint(TINT_FRACTION['400']),
    '300': tint(TINT_FRACTION['300']),
    '200': tint(TINT_FRACTION['200']),
    '100': tint(TINT_FRACTION['100']),
    '50': tint(TINT_FRACTION['50']),
  };
}

/** Base hex -> every shade as a hex string (for previews / static data). */
export function rampHexFromHex(hex: string): Record<Shade, string> {
  const [h, s, l] = convert.hex.hsl(hex.replace('#', ''));
  const ramp = rampFromHsl(h, s, l);
  const out = {} as Record<Shade, string>;
  SHADES.forEach((shade) => {
    out[shade] = `#${convert.hsl.hex(ramp[shade])}`;
  });
  // Keep the caller's exact base rather than a round-tripped approximation.
  out['500'] = hex.startsWith('#') ? hex : `#${hex}`;
  return out;
}

/** `"H S% L%"` — the format every CSS custom property in this app expects. */
export function hslVar([h, s, l]: [number, number, number]): string {
  return `${Math.round(h)} ${Math.round(s)}% ${Math.round(l)}%`;
}

type Hsl = [number, number, number];
type Rgb = [number, number, number];

const WHITE: Rgb = [255, 255, 255];
/** House ink (--c-ink-900), the dark text used on light brand colours. */
const INK: Hsl = [230, 42, 14];

const luminance = (rgb: Rgb): number => {
    const [r, g, b] = rgb.map((v) => {
        const c = v / 255;
        return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
    }) as Rgb;
    return 0.2126 * r + 0.7152 * g + 0.0722 * b;
};

/** WCAG contrast ratio of two colours, 1 to 21. */
export function contrastRatio(a: Rgb, b: Rgb): number {
    const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x) as [number, number];
    return (hi + 0.05) / (lo + 0.05);
}

/** The same hue and saturation, darkened until it reaches `min` contrast on `on`. */
function darkenUntil([h, s, l]: Hsl, min: number, on: Rgb): Hsl {
    let light = l;
    while (light > 6 && contrastRatio(convert.hsl.rgb([h, s, light]), on) < min) light -= 0.5;
    return [h, s, light];
}

/**
 * A small label in a colour the institute picked: a light tint of it, and words in the same hue,
 * darkened until they can be read on that tint. Anything but a hex colour gets no tint.
 */
export function labelTones(color: string, share = 0.1): { background: string; text: string } {
    const hex = color.replace(/^#([0-9a-f])([0-9a-f])([0-9a-f])$/i, '#$1$1$2$2$3$3');
    if (!/^#[0-9a-f]{6}$/i.test(hex)) return { background: 'transparent', text: color };
    const rgb = convert.hex.rgb(hex) as Rgb;
    const tint = rgb.map((v) => Math.round(255 - (255 - v) * share)) as Rgb;
    // From the unrounded colour, so that one which is dark enough already comes back unchanged.
    if (contrastRatio(rgb, tint) >= 4.5) {
        return { background: `#${convert.rgb.hex(tint).toLowerCase()}`, text: hex };
    }
    const text = darkenUntil(convert.rgb.hsl.raw(rgb) as Hsl, 4.6, tint);
    return {
        background: `#${convert.rgb.hex(tint).toLowerCase()}`,
        text: `#${convert.hsl.hex(text).toLowerCase()}`,
    };
}

/**
 * The deeper tones of one brand colour, each picked for the job it does:
 *
 * - `solid`  a fill that carries a white label (buttons, selected chips): the brand,
 *            a touch deeper when white would be hard to read on it.
 * - `hover`  that fill under the pointer: deeper, or lighter when the brand is near black.
 * - `600`    brand-coloured text on white or on the 50 tint, at least 4.5:1.
 * - `700`    text on the 100 tint, and pressed states.
 * - `800`, `900`  headings on a tint.
 * - `foreground`  the label on `solid`: white, or ink for a light brand (yellow, lime)
 *            that would lose its character if it were darkened far enough for white.
 */
export function brandTones(hue: number, sat: number, light: number) {
    const base: Hsl = [wrapHue(hue), clamp(sat), clamp(light)];
    const tints = rampFromHsl(...base);
    const takesWhite = contrastRatio(convert.hsl.rgb(base), WHITE) >= 2.4;
    const text = darkenUntil(base, 4.6, convert.hsl.rgb(tints['50']));
    const deep = darkenUntil([text[0], text[1], text[2] - 4], 5.6, convert.hsl.rgb(tints['100']));
    const step = (by: number): Hsl => [deep[0], deep[1], Math.max(deep[2] - by, 6)];
    const solid = takesWhite ? darkenUntil(base, 3.5, WHITE) : base;
    return {
        solid,
        hover: [solid[0], solid[1], solid[2] > 22 ? solid[2] - 5 : solid[2] + 8] as Hsl,
        '600': text,
        '700': deep,
        '800': step(6),
        '900': step(11),
        foreground: takesWhite ? ([0, 0, 100] as Hsl) : INK,
    };
}

/**
 * The left rail in an institute's own colour: a deep shade of it for the surface, pale words in
 * the same hue, and the open team on the colour itself: the tone buttons use, so what stands on
 * it can always be read. A brand that is itself nearly black gets a tile lifted clear of the
 * surface; a grey brand stays grey.
 */
export function brandRail(hue: number, sat: number, light: number) {
    const base: Hsl = [wrapHue(hue), clamp(sat), clamp(light)];
    const { solid, foreground } = brandTones(...base);
    const railSat = Math.min(62, Math.max(base[1] * 0.85, Math.min(35, base[1] * 1.4)));
    const lifted = solid[2] < 30;
    return {
        surface: [base[0], railSat, 15] as Hsl,
        surfaceHover: [base[0], railSat, 20] as Hsl,
        text: [base[0], Math.min(28, railSat), 84] as Hsl,
        active: lifted ? ([solid[0], solid[1], 30] as Hsl) : solid,
        activeText: lifted ? ([0, 0, 100] as Hsl) : foreground,
    };
}

/** Writes every brand variable (--primary*, tints and deep tones) for one base colour. */
export function applyBrand(style: CSSStyleDeclaration, base: Hsl): void {
    const ramp = rampFromHsl(...base);
    const { solid, hover, foreground, ...deep } = brandTones(...base);
    style.setProperty('--primary', hslVar(ramp['500']));
    SHADES.forEach((shade) => style.setProperty(`--primary-${shade}`, hslVar(ramp[shade])));
    Object.entries(deep).forEach(([shade, tone]) =>
        style.setProperty(`--primary-${shade}`, hslVar(tone))
    );
    style.setProperty('--primary-solid', hslVar(solid));
    style.setProperty('--primary-solid-hover', hslVar(hover));
    style.setProperty('--primary-foreground', hslVar(foreground));
}

import type { CSSProperties } from 'react';
import { rampHexFromHex } from '@/lib/theme-ramp';

/*
 * Colours for the learner skin scale models.
 *
 * Two kinds of value live here, and both reach the models through inline
 * style rather than admin tokens:
 *  - the institute's brand colour and its tints, which are dynamic (the admin
 *    may be editing an unsaved custom colour), and
 *  - each skin's own fixed colours, copied from the learner app's skin
 *    stylesheets. The admin theme does not carry them (they are learner skin
 *    tokens, not admin ones), and the models must show the learner app, not
 *    the admin chrome.
 * The two apps share no package, so these values are copied by convention,
 * like the axis previews in ThemeEditor. If a skin's colours change in the
 * learner app, update them here.
 */

type Rgb = [number, number, number];

const toRgb = (hex: string): Rgb => {
    let h = hex.replace('#', '');
    if (h.length === 3) h = h.replace(/(.)/g, '$1$1');
    const n = parseInt(h.slice(0, 6), 16);
    return Number.isNaN(n) ? [0, 0, 0] : [(n >> 16) & 255, (n >> 8) & 255, n & 255];
};

const toHex = ([r, g, b]: Rgb) =>
    '#' + [r, g, b].map((v) => Math.round(v).toString(16).padStart(2, '0')).join('');

const WHITE: Rgb = [255, 255, 255];
/** The deep ink the learner app mixes into a colour to make its "lip". */
const DEEP_INK: Rgb = [17, 24, 39];
/** What the learner app's Coaching skin mixes a brand toward for its dark band, and the band of a warm brand. */
const COACH_NIGHT: Rgb = [11, 16, 32];
const COACH_NAVY: Rgb = [24, 33, 63];

const mix = (hex: string, toward: Rgb, amount: number) => {
    const from = toRgb(hex);
    return toHex([0, 1, 2].map((i) => from[i]! + (toward[i]! - from[i]!) * amount) as Rgb);
};

const luminance = (hex: string) => {
    const lin = toRgb(hex).map((v) => {
        const s = v / 255;
        return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    });
    return 0.2126 * lin[0]! + 0.7152 * lin[1]! + 0.0722 * lin[2]!;
};

const contrast = (a: string, b: string) => {
    const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x) as [number, number];
    return (hi + 0.05) / (lo + 0.05);
};

/** The institute brand colour as each skin uses it. */
export interface BrandPalette {
    solid: string;
    tint50: string;
    tint100: string;
    tint200: string;
    tint300: string;
    /** Lighter top of Corporate's primary button. */
    tint400: string;
    /** Darker edge under a "lip" button (Play, Fun). */
    lip: string;
    /** Fun's brand: darkened until text on its tint passes 4.5:1, as the Fun skin does. */
    funSolid: string;
    funTint: string;
    funLip: string;
    /** Coaching: the dark band over the home, brand-coloured text, and the wash behind it. */
    coachHeader: string;
    coachInk: string;
    coachSoft: string;
}

/**
 * Coaching's dark band, as components/design-system/coaching/brand-colours.ts
 * works it out in the learner app: a deep ink of the brand, or navy for an
 * orange or yellow brand (which would turn brown).
 */
function coachHeader(brandHex: string): string {
    const [r, g, b] = toRgb(brandHex);
    const max = Math.max(r, g, b);
    const min = Math.min(r, g, b);
    const spread = max - min;
    if (spread >= 0.12 * 255 && b === min) {
        const hue = max === r ? (60 * (g - b)) / spread : 60 * (2 + (b - r) / spread);
        if (hue >= 14 && hue <= 75) return toHex(COACH_NAVY);
    }
    for (let step = 0.74; step < 1; step += 0.02) {
        const hex = mix(brandHex, COACH_NIGHT, step);
        if (contrast(hex, toHex(WHITE)) >= 11) return hex;
    }
    return toHex(COACH_NIGHT);
}

export function brandPalette(brandHex: string): BrandPalette {
    const ramp = rampHexFromHex(brandHex);
    const solid = ramp['500'];
    const funTint = mix(solid, WHITE, 0.88);
    let funSolid = solid;
    for (let step = 0.04; contrast(funSolid, funTint) < 4.5 && step <= 0.6; step += 0.04) {
        funSolid = mix(solid, DEEP_INK, step);
    }
    const coachSoft = mix(solid, WHITE, 0.9);
    let coachInk = solid;
    for (let step = 0.04; contrast(coachInk, coachSoft) < 4.5 && step <= 0.8; step += 0.04) {
        coachInk = mix(solid, DEEP_INK, step);
    }
    return {
        coachHeader: coachHeader(solid),
        coachInk,
        coachSoft,
        solid,
        tint50: ramp['50'],
        tint100: ramp['100'],
        tint200: ramp['200'],
        tint300: ramp['300'],
        tint400: ramp['400'],
        lip: mix(solid, DEEP_INK, 0.35),
        funSolid,
        funTint,
        funLip: mix(funSolid, DEEP_INK, 0.35),
    };
}

/* ------------------------------------------------------------------ */
/* Fixed skin colours (copied from the learner skin stylesheets)        */
/* ------------------------------------------------------------------ */

/** styles/play-theme.css: the fixed colours Play and Cleaner Play share. */
export const PLAY = {
    success: '#58CC02', // design-lint-ignore: learner Play token --play-c-success
    successDeep: '#46A302', // design-lint-ignore: learner Play token --play-c-success-deep
    ink: '#262D38', // design-lint-ignore: learner Play token --play-ink-rgb
    muted: '#9AA3AF', // design-lint-ignore: a quiet caret on a white Play card
} as const;

/**
 * styles/play-theme.css, "PLAY PROPER": the hues Play tints its cards in.
 * Each card names one hue for what it is about (sky for courses, grape for
 * tests, coral for live classes, tangerine for the streak, sun for points and
 * reviews, mint for attendance). `fill` is the bright colour, `fg` the label
 * on it, `ink` the text on `soft`, `line` the card's edge, `lip` its lip.
 */
export interface PlayTone {
    fill: string;
    fg: string;
    ink: string;
    soft: string;
    line: string;
    lip: string;
}

export const PLAY_TONES = {
    sky: {
        fill: '#1CB0F6', // design-lint-ignore: learner Play token --play-c-info
        fg: '#04364D', // design-lint-ignore: learner Play sky tone, label on the fill
        ink: '#0B6F9D', // design-lint-ignore: learner Play sky tone, ink
        soft: '#E0F4FE', // design-lint-ignore: learner Play sky tone, card
        line: '#A8DFFB', // design-lint-ignore: learner Play sky tone, edge
        lip: '#7DD0F9', // design-lint-ignore: learner Play sky tone, lip
    },
    grape: {
        fill: '#CE82FF', // design-lint-ignore: learner Play token --play-c-accent
        fg: '#43096F', // design-lint-ignore: learner Play grape tone, label on the fill
        ink: '#8A3BBF', // design-lint-ignore: learner Play grape tone, ink
        soft: '#F5E9FF', // design-lint-ignore: learner Play grape tone, card
        line: '#E3BDFF', // design-lint-ignore: learner Play grape tone, edge
        lip: '#D49BFF', // design-lint-ignore: learner Play grape tone, lip
    },
    coral: {
        fill: '#FF4B4B', // design-lint-ignore: learner Play token --play-c-danger
        fg: '#460000', // design-lint-ignore: learner Play coral tone, label on the fill
        ink: '#C81E1E', // design-lint-ignore: learner Play coral tone, ink
        soft: '#FFE9E9', // design-lint-ignore: learner Play coral tone, card
        line: '#FFBDBD', // design-lint-ignore: learner Play coral tone, edge
        lip: '#FF9C9C', // design-lint-ignore: learner Play coral tone, lip
    },
    tangerine: {
        fill: '#FF9600', // design-lint-ignore: learner Play token --play-c-warn
        fg: '#4D2C00', // design-lint-ignore: learner Play tangerine tone, label on the fill
        ink: '#9A5A00', // design-lint-ignore: learner Play tangerine tone, ink
        soft: '#FFF0D9', // design-lint-ignore: learner Play tangerine tone, card
        line: '#FFD699', // design-lint-ignore: learner Play tangerine tone, edge
        lip: '#FFC266', // design-lint-ignore: learner Play tangerine tone, lip
    },
    sun: {
        fill: '#FFC800', // design-lint-ignore: learner Play token --play-c-gold
        fg: '#4A3900', // design-lint-ignore: learner Play sun tone, label on the fill
        ink: '#836700', // design-lint-ignore: learner Play sun tone, ink
        soft: '#FFF6D1', // design-lint-ignore: learner Play sun tone, card
        line: '#FFE585', // design-lint-ignore: learner Play sun tone, edge
        lip: '#FFD94D', // design-lint-ignore: learner Play sun tone, lip
    },
    mint: {
        fill: '#58CC02', // design-lint-ignore: learner Play token --play-c-success
        fg: '#173B00', // design-lint-ignore: learner Play mint tone, label on the fill
        ink: '#3A7410', // design-lint-ignore: learner Play mint tone, ink
        soft: '#E8F7D9', // design-lint-ignore: learner Play mint tone, card
        line: '#BFE89B', // design-lint-ignore: learner Play mint tone, edge
        lip: '#A2DD70', // design-lint-ignore: learner Play mint tone, lip
    },
} as const satisfies Record<string, PlayTone>;

/*
 * The institute's colour as Play and Cleaner Play draw with it. This is the
 * learner app's own working (components/design-system/play/brand-colours.ts
 * there), number for number, so a preview takes the same turns the learner
 * app does: a pale brand gets a dark label, an orange hero gets a white
 * button instead of a gold one, a grey brand falls back to Play's green.
 * If those rules change in the learner app, change them here.
 */

type Hsl = [number, number, number];

const rgbToHsl = ([r8, g8, b8]: Rgb): Hsl => {
    const r = r8 / 255;
    const g = g8 / 255;
    const b = b8 / 255;
    const max = Math.max(r, g, b);
    const min = Math.min(r, g, b);
    const delta = max - min;
    const lightness = (max + min) / 2;
    if (delta === 0) return [0, 0, lightness];
    const saturation = delta / (1 - Math.abs(2 * lightness - 1));
    const hue =
        max === r ? ((g - b) / delta) % 6 : max === g ? (b - r) / delta + 2 : (r - g) / delta + 4;
    return [(hue * 60 + 360) % 360, saturation, lightness];
};

const hslToHex = ([hue, saturation, lightness]: Hsl) => {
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
    return toHex([(r + m) * 255, (g + m) * 255, (b + m) * 255]);
};

/** The colour with its lightness lowered by `amount` (0..1), hue and saturation kept. */
const darker = (hsl: Hsl, amount: number) =>
    hslToHex([hsl[0], hsl[1], Math.max(0, hsl[2] - amount)]);

/** The first shade, darkening in 1% steps, that reads at `target` against `ground`. */
const darkenUntil = (hsl: Hsl, ground: string, target: number, limit: number) => {
    for (let amount = 0; amount <= limit + 1e-9; amount += 0.01) {
        const hex = darker(hsl, amount);
        if (contrast(hex, ground) >= target) return hex;
    }
    return darker(hsl, limit);
};

const hueOf = (hex: string) => rgbToHsl(toRgb(hex))[0];
const hueGap = (a: number, b: number) => {
    const gap = Math.abs(a - b) % 360;
    return gap > 180 ? 360 - gap : gap;
};

const PURE_WHITE = '#FFFFFF'; // design-lint-ignore: white label and mixing target
const PLAY_DARK = '#1F2933'; // design-lint-ignore: learner Play label on a pale brand
const PLAY_DARK_LIP = '#0C1116'; // design-lint-ignore: learner Play dark button lip
const PLAY_GOLD_LIP = '#D9A600'; // design-lint-ignore: learner Play gold button lip
const PLAY_LINE = '#E4E7EC'; // design-lint-ignore: learner Play token --play-line
const PLAY_LINE_DEEP = '#D3D8E0'; // design-lint-ignore: learner Play token --play-line-deep

export interface PlayLook {
    /** The filled button and the active state, the label on it, the lip under it. */
    fill: string;
    fg: string;
    deep: string;
    /** Brand-coloured text and icons on white and on `soft`. */
    ink: string;
    /** The lightest wash (Cleaner Play's hero), and the shapes drawn on it. */
    soft: string;
    tint: string;
    /** A white card's hairline and lip: a cool grey carrying a little of the brand. */
    line: string;
    lineDeep: string;
    /** Play's one button that stands on the filled hero, its label and lip… */
    pop: string;
    popFg: string;
    popDeep: string;
    /** …and the round chip in it that holds the play icon. */
    popChip: string;
    popChipFg: string;
}

export function playLook(brand: BrandPalette): PlayLook {
    // A brand with almost no colour has nothing to tint with: Play keeps its green.
    const base = rgbToHsl(toRgb(brand.solid))[1] < 0.14 ? PLAY.success : brand.solid;
    const hsl = rgbToHsl(toRgb(base));
    const soft = mix(base, WHITE, 0.9);

    // White on the fill at 3:1, giving up at most 14% lightness for it;
    // a brand too pale for that keeps its colour and takes a dark label.
    const filled = darkenUntil(hsl, PURE_WHITE, 3, 0.14);
    const carriesWhite = contrast(filled, PURE_WHITE) >= 3;
    const fill = carriesWhite ? filled : base;
    const fg = carriesWhite ? PURE_WHITE : PLAY_DARK;
    const deep = darker(rgbToHsl(toRgb(fill)), 0.1);

    const shared = {
        fill,
        fg,
        deep,
        ink: darkenUntil(hsl, soft, 4.5, 1),
        soft,
        tint: mix(base, WHITE, 0.76),
        line: mix(PLAY_LINE, toRgb(fill), 0.1),
        lineDeep: mix(PLAY_LINE_DEEP, toRgb(fill), 0.1),
    };

    // The button on the filled hero has to stand out from it: dark on a pale
    // hero, gold where gold shows up, white on a hero gold would sink into.
    if (!carriesWhite) {
        return {
            ...shared,
            pop: PLAY_DARK,
            popFg: PURE_WHITE,
            popDeep: PLAY_DARK_LIP,
            popChip: PURE_WHITE,
            popChipFg: PLAY_DARK,
        };
    }
    const gold = PLAY_TONES.sun;
    const goldShows =
        contrast(gold.fill, fill) >= 1.5 && hueGap(hueOf(gold.fill), hueOf(fill)) >= 30;
    if (goldShows) {
        return {
            ...shared,
            pop: gold.fill,
            popFg: gold.fg,
            popDeep: PLAY_GOLD_LIP,
            popChip: PURE_WHITE,
            popChipFg: gold.ink,
        };
    }
    return {
        ...shared,
        pop: PURE_WHITE,
        popFg: darkenUntil(hsl, mix(base, WHITE, 0.86), 4.5, 1),
        popDeep: deep,
        popChip: fill,
        popChipFg: fg,
    };
}

/** styles/default-theme.css (the learner's default look) */
export const DEFAULT_LOOK = {
    canvas: '#F4F5F8', // design-lint-ignore: learner default-look token --dflt-canvas
    /** A card's lift there: a hairline ring in place of a drawn edge, and a soft shadow. */
    lift: '0 0 0 1px rgb(16 24 40 / 0.045), 0 1px 2px 0 rgb(16 24 40 / 0.04), 0 10px 24px -12px rgb(16 24 40 / 0.1)',
} as const;

/**
 * The ink the learner theme puts on the brand colour (--primary-foreground in
 * theme-provider.tsx): dark once the brand is lighter than 60%, so a letter on
 * a pale brand still reads.
 */
export const inkOnBrand = (hex: string) => {
    const [r, g, b] = toRgb(hex);
    // A whole-number percentage, as the learner app's colour conversion gives it.
    const lightness = Math.round((Math.max(r, g, b) + Math.min(r, g, b)) / 5.1);
    return lightness > 60 ? '#0F172A' : '#F8FAFC'; // design-lint-ignore: learner --primary-foreground, dark and light
};

/** styles/coaching-theme.css: the hues of the home's icon tiles. */
export const COACH_TONES = [
    { ink: '#2563c9', soft: '#e8f0fd' }, // design-lint-ignore: learner Coaching tone blue
    { ink: '#c43f30', soft: '#fdecea' }, // design-lint-ignore: learner Coaching tone coral
    { ink: '#6b46c9', soft: '#f0ebfc' }, // design-lint-ignore: learner Coaching tone violet
    { ink: '#1a7d4b', soft: '#e6f5ed' }, // design-lint-ignore: learner Coaching tone green
] as const;

/** styles/corporate-theme.css */
export const CORPORATE = {
    canvas: '#F7F8FA', // design-lint-ignore: learner Corporate token --canvas
    line: '#E3E6EC', // design-lint-ignore: learner Corporate token --border
} as const;

/** styles/fun/base.css and the Fun design */
export const FUN = {
    ink: '#1F2333', // design-lint-ignore: learner Fun token --fun-ink
    ink2: '#3E4456', // design-lint-ignore: learner Fun token --fun-ink-2
    muted: '#5B6275', // design-lint-ignore: learner Fun token --fun-muted
    lineCard: '#ECEEF4', // design-lint-ignore: learner Fun token --fun-line-card
    lineNav: '#F0F1F6', // design-lint-ignore: learner Fun token --fun-line-nav
    lineButton: '#D6D9E3', // design-lint-ignore: learner Fun token --fun-line-button
    success: '#16A34A', // design-lint-ignore: learner Fun token --fun-success
    successStrong: '#15803D', // design-lint-ignore: learner Fun token --fun-success-strong
    successTint: '#E9FBEF', // design-lint-ignore: learner Fun token --fun-success-tint
    successTrack: '#BBF0CC', // design-lint-ignore: learner Fun token --fun-success-track
    live: '#E11D48', // design-lint-ignore: learner Fun token --fun-live
    liveText: '#BE123C', // design-lint-ignore: learner Fun token --fun-live-text
    liveTint: '#FFEFF4', // design-lint-ignore: learner Fun token --fun-live-tint
    liveLine: '#FBD5DF', // design-lint-ignore: Fun wrong-answer row edge
    liveRow: '#FFF7F9', // design-lint-ignore: Fun wrong-answer row
    info: '#1D4ED8', // design-lint-ignore: learner Fun token --fun-info
    infoTint: '#EAF2FF', // design-lint-ignore: learner Fun token --fun-info-tint
    testTint: '#FFF7D6', // design-lint-ignore: learner Fun token --fun-test-tint
    testRing: '#FDE68A', // design-lint-ignore: learner Fun token --fun-test-icon-bg
    highlight: '#FDE047', // design-lint-ignore: learner Fun token --fun-highlight
    streakBg: '#FFF4E5', // design-lint-ignore: learner Fun token --fun-streak-bg
    streakText: '#9A3412', // design-lint-ignore: learner Fun token --fun-streak-text
    flame: '#FB923C', // design-lint-ignore: learner Fun token --fun-flame
    /** One colour per course, in list order. */
    courses: [
        { solid: '#BE185D', lip: '#831843', light: '#DB2777' }, // design-lint-ignore: Fun course colour
        { solid: '#6D28D9', lip: '#4C1D95', light: '#8B5CF6' }, // design-lint-ignore: Fun course colour
        { solid: '#0F766E', lip: '#134E4A', light: '#14B8A6' }, // design-lint-ignore: Fun course colour
        { solid: '#C2410C', lip: '#7C2D12', light: '#F97316' }, // design-lint-ignore: Fun course colour
    ],
    violetSoft: '#F6F2FF', // design-lint-ignore: Fun formula box
    violetTrack: '#F1EBFF', // design-lint-ignore: Fun lesson progress track
    violetInk: '#5B21B6', // design-lint-ignore: Fun formula text
    violetLine: '#C4B5FD', // design-lint-ignore: Fun video artwork
    confetti: ['#F472B6', '#60A5FA', '#34D399', '#A78BFA', '#FB923C'], // design-lint-ignore: Fun result confetti
} as const;

/** styles/neon-city/base.css and the Neon City design */
export const NEON = {
    night: '#120A2A', // design-lint-ignore: learner Neon City token --neon-night
    card: '#1E1342', // design-lint-ignore: learner Neon City token --neon-card
    raised: '#2A1B57', // design-lint-ignore: learner Neon City token --neon-raised
    line: '#3A2A70', // design-lint-ignore: learner Neon City token --neon-line
    text: '#FFFFFF', // design-lint-ignore: learner Neon City token --neon-text
    soft: '#E7DDFF', // design-lint-ignore: learner Neon City token --neon-text-soft
    quiet: '#C4B8E8', // design-lint-ignore: learner Neon City token --neon-text-quiet
    pink: '#FF3D8B', // design-lint-ignore: learner Neon City token --neon-pink
    pinkLip: '#A3155A', // design-lint-ignore: learner Neon City token --neon-pink-lip
    gold: '#FFC94A', // design-lint-ignore: learner Neon City token --neon-gold
    goldLip: '#A87A12', // design-lint-ignore: learner Neon City token --neon-gold-lip
    aqua: '#2EE6D6', // design-lint-ignore: learner Neon City token --neon-aqua
    coral: '#FF6B6B', // design-lint-ignore: learner Neon City token --neon-coral
    starOff: '#6E5BA8', // design-lint-ignore: Neon City empty star
    /** The sunset: sky top to horizon, the sun's two ends, the buildings. */
    sky: ['#170A36', '#4E1873', '#B8267C', '#FF6A4D'], // design-lint-ignore: Neon City scene
    sun: ['#FFE27A', '#FF3D8B'], // design-lint-ignore: Neon City scene
    building: '#1B0A36', // design-lint-ignore: Neon City scene
    palm: '#0D0520', // design-lint-ignore: Neon City scene
    /** Course colours, in list order (bright fills, night text on them). */
    courses: ['#2EE6D6', '#FF8A3D', '#9B7BFF'], // design-lint-ignore: Neon City course colours
} as const;

/** Neon City's type: Anton for headings, Manrope for the rest. */
export const NEON_DISPLAY = "Anton, Impact, 'Arial Narrow', sans-serif";
export const NEON_FONT = 'Manrope, system-ui, sans-serif';

/**
 * The use-case skins (styles/stage, styles/calm, styles/pulse, styles/clinic in
 * the learner app): the few colours a scale model needs from each.
 */
export interface UseCaseLook {
    page: string;
    card: string;
    line: string;
    ink: string;
    quiet: string;
    /** The top band behind the greeting, and the ink on it. */
    band: string;
    bandInk: string;
    /** The resume card and the ink on it. */
    hero: string;
    heroInk: string;
    /** The main button and its label; lip under it. */
    action: string;
    actionInk: string;
    actionLip: string;
    /** The main action outside the resume card (lesson Next, result Next, active tab). */
    main: string;
    mainInk: string;
    mainLip: string;
    /** Accent for the label above the resume card and progress. */
    accent: string;
    track: string;
    courses: readonly string[];
    display: string;
    body: string;
    italic: boolean;
    upper: boolean;
    pill: boolean;
    /** The art behind the greeting when the look is built, not fixed (Clinic). */
    motif?: 'molecule';
}

export const STAGE: UseCaseLook = {
    page: '#FFF8EE', // design-lint-ignore: learner Stage token --stage-ivory
    card: '#FFFFFF', // design-lint-ignore: learner Stage card
    line: '#F0DCC8', // design-lint-ignore: learner Stage token --stage-line
    ink: '#2B1630', // design-lint-ignore: learner Stage token --stage-plum
    quiet: '#6B4E64', // design-lint-ignore: learner Stage token --stage-quiet
    band: '#A3134D', // design-lint-ignore: learner Stage token --stage-magenta
    bandInk: '#FFFFFF', // design-lint-ignore: white on magenta
    hero: '#2B1630', // design-lint-ignore: learner Stage token --stage-plum
    heroInk: '#FFFFFF', // design-lint-ignore: white on plum
    action: '#F2A007', // design-lint-ignore: learner Stage token --stage-marigold
    actionInk: '#2B1630', // design-lint-ignore: plum on marigold
    actionLip: '#A86E00', // design-lint-ignore: learner Stage token --stage-marigold-lip
    main: '#A3134D', // design-lint-ignore: learner Stage token --stage-magenta
    mainInk: '#FFFFFF', // design-lint-ignore: white on magenta
    mainLip: '#6E0D34', // design-lint-ignore: learner Stage token --stage-magenta-lip
    accent: '#F2A007', // design-lint-ignore: learner Stage token --stage-marigold
    track: '#4A2E50', // design-lint-ignore: learner Stage token --stage-plum-2
    courses: ['#A3134D', '#0E7C7B', '#C2410C'], // design-lint-ignore: Stage course colours
    display: 'Fraunces, Georgia, serif',
    body: 'Outfit, system-ui, sans-serif',
    italic: true,
    upper: false,
    pill: false,
};

export const CALM: UseCaseLook = {
    page: '#F6F3EC', // design-lint-ignore: learner Calm token --calm-sand
    card: '#FFFFFF', // design-lint-ignore: learner Calm card
    line: '#E5E0D3', // design-lint-ignore: learner Calm token --calm-line
    ink: '#23302A', // design-lint-ignore: learner Calm token --calm-ink
    quiet: '#5E6B62', // design-lint-ignore: learner Calm token --calm-quiet
    band: '#E9EFE6', // design-lint-ignore: learner Calm token --calm-mist
    bandInk: '#23302A', // design-lint-ignore: learner Calm token --calm-ink
    hero: '#FFFFFF', // design-lint-ignore: learner Calm card
    heroInk: '#23302A', // design-lint-ignore: learner Calm token --calm-ink
    action: '#3F6B4F', // design-lint-ignore: learner Calm token --calm-sage
    actionInk: '#FFFFFF', // design-lint-ignore: white on sage
    actionLip: '#2E5039', // design-lint-ignore: learner Calm token --calm-sage-lip
    main: '#3F6B4F', // design-lint-ignore: learner Calm token --calm-sage
    mainInk: '#FFFFFF', // design-lint-ignore: white on sage
    mainLip: '#2E5039', // design-lint-ignore: learner Calm token --calm-sage-lip
    accent: '#3F6B4F', // design-lint-ignore: learner Calm token --calm-sage
    track: '#E3ECE1', // design-lint-ignore: learner Calm progress track
    courses: ['#3F6B4F', '#A4502F', '#2F6F73'], // design-lint-ignore: Calm course colours
    display: "'Cormorant Garamond', Georgia, serif",
    body: "'Nunito Sans', system-ui, sans-serif",
    italic: false,
    upper: false,
    pill: true,
};

export const PULSE: UseCaseLook = {
    page: '#0F1012', // design-lint-ignore: learner Pulse token --pulse-night
    card: '#1A1C20', // design-lint-ignore: learner Pulse token --pulse-card
    line: '#2F333A', // design-lint-ignore: learner Pulse token --pulse-line
    ink: '#FFFFFF', // design-lint-ignore: learner Pulse token --pulse-text
    quiet: '#A8ADB7', // design-lint-ignore: learner Pulse token --pulse-quiet
    band: '#0F1012', // design-lint-ignore: learner Pulse token --pulse-night
    bandInk: '#C8FF2E', // design-lint-ignore: learner Pulse token --pulse-volt
    hero: '#C8FF2E', // design-lint-ignore: learner Pulse token --pulse-volt
    heroInk: '#0F1012', // design-lint-ignore: charcoal on volt
    action: '#0F1012', // design-lint-ignore: charcoal button on the volt card
    actionInk: '#C8FF2E', // design-lint-ignore: volt on charcoal
    actionLip: '#000000', // design-lint-ignore: Pulse button lip
    main: '#C8FF2E', // design-lint-ignore: learner Pulse token --pulse-volt
    mainInk: '#0F1012', // design-lint-ignore: charcoal on volt
    mainLip: '#7F9E1E', // design-lint-ignore: learner Pulse token --pulse-volt-lip
    accent: '#0F1012', // design-lint-ignore: charcoal on volt
    track: '#A7D42A', // design-lint-ignore: Pulse progress track on volt
    courses: ['#C8FF2E', '#FF8A3D', '#2EE6D6'], // design-lint-ignore: Pulse course colours
    display: "'Barlow Condensed', 'Arial Narrow', sans-serif",
    body: 'Inter, system-ui, sans-serif',
    italic: true,
    upper: true,
    pill: false,
};

/** The Play and Cleaner Play mascot, drawn as simple shapes. */
export const MASCOT = {
    skin: '#F1C7A0', // design-lint-ignore: mascot artwork
    hair: '#7A4A2A', // design-lint-ignore: mascot artwork
    shirt: '#7D8B4A', // design-lint-ignore: mascot artwork
    scarf: '#C65A2E', // design-lint-ignore: mascot artwork
    boot: '#5A3A22', // design-lint-ignore: mascot artwork
} as const;

/** The Fun skin's type: Nunito when the device has it, else a heavy system face. */
export const FUN_FONT =
    "Nunito, 'Nunito Sans', ui-rounded, 'SF Pro Rounded', 'Arial Rounded MT Bold', system-ui, sans-serif";

/* ------------------------------------------------------------------ */
/* Style helpers                                                        */
/* ------------------------------------------------------------------ */
/* Each returns the one dynamic property it names, so a model reads as
   Tailwind for structure plus a colour taken from this file. */

export const bg = (color: string): CSSProperties => ({ backgroundColor: color });
export const fg = (color: string): CSSProperties => ({ color });
export const edge = (color: string): CSSProperties => ({ borderColor: color });
/** A 3D "lip": a solid shadow straight below, as Play and Fun buttons have. */
export const lip = (color: string, px = 4): CSSProperties => ({
    boxShadow: `0 ${px}px 0 ${color}`,
});
/** The default look's floating card: no drawn edge, a ring and a soft shadow. */
export const lift = (): CSSProperties => ({ boxShadow: DEFAULT_LOOK.lift });
export const merge = (...styles: CSSProperties[]): CSSProperties => Object.assign({}, ...styles);

/** Night navy the learner Clinic skin mixes the brand into for its deep panels. */
const CLINIC_NIGHT: Rgb = [11, 26, 43];

/**
 * Clinic (styles/clinic in the learner app) keeps the institute brand as its
 * action colour, so its look is built from the brand: the resume card is the
 * brand darkened toward night navy only until white text reads at 7:1 (as the
 * learner's clinicPanelColours), the progress glow the brand mixed with white.
 */
export function clinicLook(brand: BrandPalette): UseCaseLook {
    let deep = brand.funSolid;
    for (let t = 0.06; contrast(deep, '#FFFFFF') < 7 && t <= 1; t += 0.06) { // design-lint-ignore: white text
        deep = mix(brand.funSolid, CLINIC_NIGHT, t);
    }
    return {
        page: '#F3F7F9', // design-lint-ignore: learner Clinic token --clinic-page
        card: '#FFFFFF', // design-lint-ignore: learner Clinic card
        line: '#DCE6EC', // design-lint-ignore: learner Clinic token --clinic-line
        ink: '#10243B', // design-lint-ignore: learner Clinic token --clinic-ink
        quiet: '#4B5D70', // design-lint-ignore: learner Clinic token --clinic-quiet
        band: '#F3F7F9', // design-lint-ignore: learner Clinic token --clinic-page
        bandInk: '#10243B', // design-lint-ignore: learner Clinic token --clinic-ink
        hero: deep,
        heroInk: '#FFFFFF', // design-lint-ignore: white on the deep panel
        action: '#FFFFFF', // design-lint-ignore: white button on the deep panel
        actionInk: deep,
        actionLip: mix(deep, CLINIC_NIGHT, 0.6),
        main: brand.funSolid,
        mainInk: '#FFFFFF', // design-lint-ignore: white on the brand
        mainLip: brand.funLip,
        accent: mix(brand.funSolid, WHITE, 0.45),
        track: mix(deep, WHITE, 0.22),
        courses: [brand.funSolid, '#4338CA', '#A84E08'], // design-lint-ignore: Clinic course colours 1 and 2
        display: "'Source Serif 4', Georgia, serif",
        body: 'Inter, system-ui, sans-serif',
        italic: false,
        upper: false,
        pill: false,
        motif: 'molecule',
    };
}

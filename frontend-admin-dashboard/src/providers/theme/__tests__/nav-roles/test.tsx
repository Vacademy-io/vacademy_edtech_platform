import { act, cleanup, render } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));
vi.mock('@/constants/urls', () => ({ HOLISTIC_INSTITUTE_ID: 'holistic-inst' }));

import themeData from '@/constants/themes/theme.json';
import { brandRail, brandTones, hslVar } from '@/lib/theme-ramp';
import { THEME_ROLE_SETTINGS_KEY, type ThemeRoleSettings } from '@/types/theme-role-settings';
import { ThemeProvider, useTheme } from '../../theme-provider';

if (typeof globalThis.localStorage === 'undefined' || !globalThis.localStorage) {
    const store = new Map<string, string>();
    Object.defineProperty(globalThis, 'localStorage', {
        configurable: true,
        value: {
            getItem: (k: string) => store.get(k) ?? null,
            setItem: (k: string, v: string) => void store.set(k, String(v)),
            removeItem: (k: string) => void store.delete(k),
            clear: () => store.clear(),
        },
    });
}

// Institutes' colours as test data.
const MAROON = '#9B2242'; // design-lint-ignore: test data
const AMBER = '#FFB300'; // design-lint-ignore: test data
const ORANGE = '#ED7424'; // design-lint-ignore: test data
const NEAR_BLACK = '#111111'; // design-lint-ignore: test data
const CREAM = '#FFF8E7'; // design-lint-ignore: test data
const DEEP_TINT = '#C9CBE8'; // design-lint-ignore: test data
const SHORT_HEX = '#a3c'; // design-lint-ignore: test data
const SHORT_HEX_LONG = '#aa33cc'; // design-lint-ignore: test data
const WHITE = '#FFFFFF'; // design-lint-ignore: test data
/** The colour of the 'blue' entry in the list of ready-made colours. */
const BLUE = themeData.themes.find((entry) => entry.code === 'blue')!.colors['primary-500'];
/** A sidebar somebody made by hand. */
const OWN_SURFACE = '#102030'; // design-lint-ignore: test data
const OWN_HOVER = '#203040'; // design-lint-ignore: test data
const OWN_TEXT = '#C0C8D0'; // design-lint-ignore: test data
/** The Charcoal Rail preset as the editor saves it. */
const CHARCOAL = '#1C1F24'; // design-lint-ignore: test data
const CHARCOAL_HOVER = '#262A31'; // design-lint-ignore: test data
const CHARCOAL_TEXT = '#9AA1AC'; // design-lint-ignore: test data
const NAV = ['--nav-surface', '--nav-surface-hover', '--nav-active', '--nav-active-text', '--nav-text'];

let theme: ReturnType<typeof useTheme>;
const Probe = () => {
    theme = useTheme();
    return null;
};
const cssVar = (name: string) => document.documentElement.style.getPropertyValue(name);
const hsl = (hex: string): [number, number, number] => {
    const n = parseInt(hex.slice(1), 16);
    const [r, g, b] = [(n >> 16) / 255, ((n >> 8) & 255) / 255, (n & 255) / 255];
    const max = Math.max(r, g, b);
    const min = Math.min(r, g, b);
    const l = (max + min) / 2;
    if (max === min) return [0, 0, Math.round(l * 100)];
    const d = max - min;
    const s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
    const h = max === r ? (g - b) / d + (g < b ? 6 : 0) : max === g ? (b - r) / d + 2 : (r - g) / d + 4;
    return [Math.round(h * 60), Math.round(s * 100), Math.round(l * 100)];
};

/** Opens the app as an institute with this colour and these saved theme settings. */
const open = (colour: string | null, saved?: ThemeRoleSettings) => {
    if (saved) localStorage.setItem(THEME_ROLE_SETTINGS_KEY, JSON.stringify(saved));
    render(
        <ThemeProvider>
            <Probe />
        </ThemeProvider>
    );
    if (colour) act(() => theme.setPrimaryColor(colour));
};

beforeEach(() => {
    localStorage.clear();
    document.documentElement.removeAttribute('style');
});
afterEach(cleanup);

describe('the rail with nothing saved', () => {
    it('stays the house rail for an institute on the starting colour', () => {
        open(null);
        for (const name of [...NAV, '--nav-mark', '--brand-deep']) expect(cssVar(name), name).toBe('');
        expect(localStorage.getItem('theme-brand-hex')).toBeNull();
    });

    it('stays the house rail when the starting colour comes as a hex', () => {
        open(ORANGE);
        for (const name of [...NAV, '--nav-mark', '--brand-deep']) expect(cssVar(name), name).toBe('');
        expect(localStorage.getItem('theme-brand-hex')).toBeNull();
    });

    it("takes a deep shade of an institute's own colour, with the open team on the colour itself", () => {
        open(MAROON);
        const rail = brandRail(...hsl(MAROON));
        expect(cssVar('--nav-surface')).toBe(hslVar(rail.surface));
        expect(cssVar('--nav-surface-hover')).toBe(hslVar(rail.surfaceHover));
        expect(cssVar('--nav-text')).toBe(hslVar(rail.text));
        // The tile is the tone the buttons use, with the same label colour.
        expect(cssVar('--nav-active')).toBe(cssVar('--primary-solid'));
        expect(cssVar('--nav-active-text')).toBe(cssVar('--primary-foreground'));
        expect(cssVar('--nav-mark')).toBe(cssVar('--nav-active-text'));
        expect(cssVar('--brand-deep')).toBe(hslVar(rail.surface));
        expect(rail.surface[2]).toBe(15);
        expect(localStorage.getItem('theme-brand-hex')).toBe(MAROON);
    });

    it('does the same for a colour chosen from the list', () => {
        open('blue');
        expect(cssVar('--nav-surface')).not.toBe('');
        expect(cssVar('--nav-active')).toBe(cssVar('--primary-solid'));
        expect(localStorage.getItem('theme-brand-hex')).toMatch(/^#[0-9a-f]{6}$/i);
    });

    it('puts dark ink, not white, on a light colour', () => {
        open(AMBER);
        expect(cssVar('--nav-active')).toBe(hslVar(hsl(AMBER)));
        expect(cssVar('--nav-active-text')).toBe(hslVar(brandTones(...hsl(AMBER)).foreground));
        expect(cssVar('--nav-active-text')).not.toBe('0 0% 100%');
    });

    it('lifts the tile clear of the rail for a colour that is nearly black', () => {
        open(NEAR_BLACK);
        expect(cssVar('--nav-surface')).toBe('0 0% 15%');
        expect(cssVar('--nav-active')).toBe('0 0% 30%');
        expect(cssVar('--nav-active-text')).toBe('0 0% 100%');
    });

    it('goes back to the house rail when the institute returns to the starting colour', () => {
        open(MAROON);
        act(() => theme.setPrimaryColor('primary'));
        for (const name of [...NAV, '--nav-mark', '--brand-deep']) expect(cssVar(name), name).toBe('');
        expect(localStorage.getItem('theme-brand-hex')).toBeNull();
    });
});

describe('the rail with saved colours', () => {
    const custom: ThemeRoleSettings = {
        mode: 'custom',
        roles: {
            nav: {
                surface: OWN_SURFACE,
                surfaceHover: OWN_HOVER,
                active: WHITE,
                activeText: OWN_SURFACE,
                text: OWN_TEXT,
            },
        },
    };

    it('uses every colour the institute saved, and a stroke that shows on its tile', () => {
        open(MAROON, custom);
        expect(cssVar('--nav-surface')).toBe(hslVar(hsl(OWN_SURFACE)));
        expect(cssVar('--nav-active')).toBe('0 0% 100%');
        expect(cssVar('--nav-active-text')).toBe(hslVar(hsl(OWN_SURFACE)));
        expect(cssVar('--nav-text')).toBe(hslVar(hsl(OWN_TEXT)));
        expect(cssVar('--nav-mark')).toBe('var(--nav-active-text)');
    });

    it('takes the colour in use now for a preset, not the copy saved with it', () => {
        open(MAROON, {
            mode: 'preset',
            roles: {
                nav: {
                    surface: CHARCOAL,
                    surfaceHover: CHARCOAL_HOVER,
                    active: ORANGE,
                    activeText: WHITE,
                    text: CHARCOAL_TEXT,
                },
            },
        });
        expect(cssVar('--nav-surface')).toBe(hslVar(hsl(CHARCOAL)));
        expect(cssVar('--nav-active')).toBe(cssVar('--primary-solid'));
        expect(cssVar('--nav-active')).not.toBe(hslVar(hsl(ORANGE)));
        expect(cssVar('--nav-active-text')).toBe(cssVar('--primary-foreground'));
    });

    it('reads the starting orange under an own colour as a slip in an older save', () => {
        open(MAROON, {
            mode: 'legacy',
            roles: { nav: { ...custom.roles!.nav!, active: ORANGE.toLowerCase() } },
        });
        expect(cssVar('--nav-active')).toBe(cssVar('--primary-solid'));
    });

    it('leaves a hand-made sidebar exactly as it was made, orange tile included', () => {
        open(MAROON, {
            mode: 'custom',
            roles: { nav: { ...custom.roles!.nav!, surface: MAROON, active: ORANGE } },
        });
        expect(cssVar('--nav-surface')).toBe(hslVar(hsl(MAROON)));
        expect(cssVar('--nav-active')).toBe(hslVar(hsl(ORANGE)));
    });

    it('applies colours that are saved after the first paint, when the colour itself is unchanged', () => {
        // Sign-in: the page opens on the colour kept from the last visit, with nothing saved yet.
        localStorage.setItem('theme-code', 'blue');
        open(null);
        expect(cssVar('--nav-surface')).toBe(hslVar(brandRail(...hsl(BLUE)).surface));
        // The institute's answer stores its saved sidebar and names the same colour again.
        localStorage.setItem(THEME_ROLE_SETTINGS_KEY, JSON.stringify(custom));
        act(() => theme.setPrimaryColor('blue'));
        expect(cssVar('--nav-surface')).toBe(hslVar(hsl(OWN_SURFACE)));
        expect(cssVar('--nav-text')).toBe(hslVar(hsl(OWN_TEXT)));
    });

    it('leaves an orange tile alone for an institute whose colour is the starting orange', () => {
        open(null, { mode: 'custom', roles: { nav: { ...custom.roles!.nav!, active: ORANGE } } });
        expect(cssVar('--nav-active')).toBe(hslVar(hsl(ORANGE)));
    });
});

describe('around the rail', () => {
    it('gives the frame a deeper step of a saved page tint, and drops it with the tint', () => {
        open(MAROON, { mode: 'legacy', roles: { background: CREAM } });
        const [h, s, l] = hsl(CREAM);
        expect(cssVar('--background')).toBe(hslVar([h, s, l]));
        expect(cssVar('--desk')).toBe(hslVar([h, Math.min(s, 40), l - 3]));
        localStorage.removeItem(THEME_ROLE_SETTINGS_KEY);
        act(() => theme.setPrimaryColor('blue'));
        expect(cssVar('--background')).toBe('');
        expect(cssVar('--desk')).toBe('');
    });

    it('keeps a deep page tint from dragging the frame too dark', () => {
        open(MAROON, { mode: 'legacy', roles: { background: DEEP_TINT } });
        const [h, s] = hsl(DEEP_TINT);
        expect(cssVar('--desk')).toBe(hslVar([h, Math.min(s, 40), 88]));
    });

    it("names the institute's own colour for the frame, and keeps the old answer for the rest", () => {
        open(MAROON);
        expect(theme.getBrandHex()).toBe(MAROON);
        // Invoice emails, chart titles and the sidebar copy saved for the learner app.
        expect(theme.getPrimaryColorCode().toLowerCase()).toBe(ORANGE.toLowerCase());
        act(() => theme.setPrimaryColor('blue'));
        expect(theme.getBrandHex()).toBe(BLUE);
        expect(theme.getPrimaryColorCode()).toBe(BLUE);
        act(() => theme.setPrimaryColor('primary'));
        expect(theme.getBrandHex().toLowerCase()).toBe(ORANGE.toLowerCase());
    });

    it('reads a short or a long hex as the same six digits', () => {
        open(SHORT_HEX);
        expect(theme.getBrandHex().toLowerCase()).toBe(SHORT_HEX_LONG);
        expect(localStorage.getItem('theme-brand-hex')?.toLowerCase()).toBe(SHORT_HEX_LONG);
        act(() => theme.setPrimaryColor(`${MAROON}FF`));
        expect(theme.getBrandHex()).toBe(MAROON);
    });
});

describe('the first paint', () => {
    it('starts on a colour picked by hand that the last visit left behind', () => {
        localStorage.setItem('theme-custom-color', MAROON);
        open(null);
        expect(theme.primaryColor).toBe(MAROON);
        expect(cssVar('--nav-surface')).toBe(hslVar(brandRail(...hsl(MAROON)).surface));
        expect(localStorage.getItem('theme-brand-hex')).toBe(MAROON);
        expect(localStorage.getItem('theme-code')).toBeNull();
    });

    it('prefers a colour from the list when both were left behind', () => {
        localStorage.setItem('theme-custom-color', MAROON);
        localStorage.setItem('theme-code', 'blue');
        open(null);
        expect(theme.primaryColor).toBe('blue');
    });
});

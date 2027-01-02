'use client';

import type React from 'react';
import { createContext, useCallback, useContext, useEffect, useState } from 'react';
import convert from 'color-convert';
import themeData from '@/constants/themes/theme.json';
import { getInstituteId } from '@/constants/helper';
import { HOLISTIC_INSTITUTE_ID } from '@/constants/urls';
import {
    THEME_ROLE_SETTINGS_KEY,
    type NavRoleColors,
    type ThemeRoleSettings,
} from '@/types/theme-role-settings';
import { applyBrand, brandRail, hslVar } from '@/lib/theme-ramp';
import { resolveFontStack } from '@/utils/font';

type Hsl = [number, number, number];

/** The colour every institute starts with. One that still has it has not chosen its own. */
const DEFAULT_BRAND_HEX = '#ED7424';
const sameHex = (a: string | undefined, b: string) =>
    (a ?? '').replace('#', '').toLowerCase() === b.replace('#', '').toLowerCase();

/** A hex of three or eight digits as the six everything else expects; null for any other code. */
const sixDigitHex = (code: string): string | null => {
    const digits = /^#([0-9a-f]{3}|[0-9a-f]{6}|[0-9a-f]{8})$/i.exec(code.trim())?.[1];
    if (!digits) return null;
    return `#${digits.length === 3 ? digits.replace(/./g, '$&$&') : digits.slice(0, 6)}`;
};

/** The colour of the last institute seen here, for the mark shown while the app loads (index.html). */
const BRAND_HEX_KEY = 'theme-brand-hex';
const rememberBrand = (hex: string, ownColour: boolean) => {
    try {
        if (ownColour) localStorage.setItem(BRAND_HEX_KEY, hex);
        else localStorage.removeItem(BRAND_HEX_KEY);
    } catch {
        /* no storage: the mark stays grey */
    }
};

// Institute-authored page background (THEME_SETTING `background` role).
// Repaints the canvas only — --card stays white, so cards keep reading as
// raised surfaces on a tinted page. Mirrors the learner app's
// applyBackgroundRole so one saved setting themes both.
const applyBackgroundRole = () => {
    let background: string | undefined;
    try {
        const raw = localStorage.getItem(THEME_ROLE_SETTINGS_KEY);
        const parsed: ThemeRoleSettings | null = raw ? JSON.parse(raw) : null;
        background = parsed?.roles?.background;
    } catch {
        background = undefined;
    }

    const root = document.documentElement;
    if (!background) {
        // No override (or it was cleared): drop any inline value so the
        // stylesheet default (white) applies again.
        root.style.removeProperty('--background');
        root.style.removeProperty('--desk');
        return;
    }

    try {
        const [h, s, l] = convert.hex.hsl(background.replace('#', ''));
        root.style.setProperty('--background', hslVar([h, s, l]));
        // The frame around the page (menu panel, top bar) is the same tint a step deeper, so
        // that a cream page does not sit in a cool grey frame.
        root.style.setProperty(
            '--desk',
            hslVar([h, Math.min(s, 40), Math.max(Math.min(l - 3, 96), 88)])
        );
    } catch {
        // ignore malformed institute-authored hex
    }
};

// Institute-authored font (THEME_SETTING `fontFamily` role) -> --app-font-family.
// Curated key resolved via the shared resolveFontStack. No-op when unset, so
// the app keeps its bundled default for non-configured institutes.
const applyInstituteFont = () => {
    let fontFamily: string | undefined;
    try {
        const raw = localStorage.getItem(THEME_ROLE_SETTINGS_KEY);
        const parsed: ThemeRoleSettings | null = raw ? JSON.parse(raw) : null;
        fontFamily = parsed?.roles?.fontFamily;
    } catch {
        fontFamily = undefined;
    }
    if (!fontFamily) return;
    const stack = resolveFontStack(fontFamily);
    if (!stack) return;
    document.documentElement.style.setProperty('--app-font-family', stack);
    document.body.style.fontFamily = stack;
};

// The left rail (surface, hover, open team, its label, the other labels).
//
// - Colours the institute saved (THEME_SETTING `nav`) win.
// - With none saved, an institute that has chosen its own colour gets the rail in a deep shade
//   of it, with the open team on the colour itself (brandRail).
// - One that has not chosen a colour keeps the house rail from index.css: ink, with the brand
//   on the stroke of the open team.
const NAV_VARS: Record<keyof NavRoleColors, string> = {
    surface: '--nav-surface',
    surfaceHover: '--nav-surface-hover',
    active: '--nav-active',
    activeText: '--nav-active-text',
    text: '--nav-text',
};

const NAV_ROLES = Object.keys(NAV_VARS) as (keyof NavRoleColors)[];
/** The stroke on the open team: seen on whatever colour the tile under it has. */
const NAV_MARK_VAR = '--nav-mark';
/** The institute's own dark tone, for the panel of the sign-in pages. */
const BRAND_DEEP_VAR = '--brand-deep';

const applyNavRoles = (brand: Hsl, ownColour: boolean) => {
    let saved: ThemeRoleSettings | null = null;
    try {
        const raw = localStorage.getItem(THEME_ROLE_SETTINGS_KEY);
        saved = raw ? JSON.parse(raw) : null;
    } catch {
        saved = null;
    }
    const nav = saved?.roles?.nav;

    const root = document.documentElement;
    const set = (name: string, tone: Hsl) => root.style.setProperty(name, hslVar(tone));
    [...Object.values(NAV_VARS), NAV_MARK_VAR, BRAND_DEEP_VAR].forEach((name) =>
        root.style.removeProperty(name)
    );

    const rail = brandRail(...brand);
    if (ownColour) set(BRAND_DEEP_VAR, rail.surface);

    if (!nav) {
        if (!ownColour) return;
        NAV_ROLES.forEach((role) => set(NAV_VARS[role], rail[role]));
        set(NAV_MARK_VAR, rail.activeText);
        return;
    }

    NAV_ROLES.forEach((role) => {
        const hex = nav[role];
        if (!hex) return;
        try {
            const [h, s, l] = convert.hex.hsl(hex.replace('#', ''));
            set(NAV_VARS[role], [h, s, l]);
        } catch {
            // ignore malformed institute-authored hex
        }
    });
    // Every preset means "my colour on the open team". The saved copy of that colour can be
    // old (the brand was changed later) or the starting orange (what the editor stored for a
    // colour the institute picked itself), so the colour in use now is taken instead. A sidebar
    // made by hand is left exactly as it was made, orange tile included.
    if (
        saved?.mode === 'preset' ||
        (saved?.mode !== 'custom' && ownColour && sameHex(nav.active, DEFAULT_BRAND_HEX))
    ) {
        set(NAV_VARS.active, rail.active);
        set(NAV_VARS.activeText, rail.activeText);
    }
    root.style.setProperty(NAV_MARK_VAR, `var(${NAV_VARS.activeText})`);
};

type ThemeContextType = {
    primaryColor: string;
    setPrimaryColor: (color: string) => void;
    getPrimaryColorCode: () => string;
    getBrandHex: () => string;
};

const ThemeContext = createContext<ThemeContextType>({
    primaryColor: 'primary', // Store the theme code instead of hex
    setPrimaryColor: () => {},
    getPrimaryColorCode: () => '#ED7424',
    getBrandHex: () => DEFAULT_BRAND_HEX,
});

export function ThemeProvider({ children }: { children: React.ReactNode }) {
    const [primaryColor, setColour] = useState(() => {
        try {
            if (typeof window === 'undefined') return 'primary';
            // A preset is kept under 'theme-code', a colour picked by hand under
            // 'theme-custom-color'. Start on what the last visit left, so that the first paint
            // already wears the institute's colour and not the starting orange.
            return (
                localStorage.getItem('theme-code') ||
                localStorage.getItem('theme-custom-color') ||
                'primary'
            );
        } catch {
            return 'primary';
        }
    }); // Default theme code
    // Saved sidebar colours, page tint and font arrive after the first paint: the institute's
    // answer stores them and then names the colour again. A colour that has not changed must
    // still be applied again then, or they wait for the next reload.
    const [applied, setApplied] = useState(0);
    const setPrimaryColor = useCallback((color: string) => {
        setColour(color);
        setApplied((count) => count + 1);
    }, []);

    // As it always answered: the starting orange for a colour picked by hand. Invoice emails,
    // chart titles and the copy of the sidebar saved for the learner app are built from it, so
    // it stays; the frame of this app asks getBrandHex.
    const getPrimaryColorCode = () => {
        return (
            themeData.themes.find((theme) => theme.code === primaryColor)?.colors['primary-500'] ||
            DEFAULT_BRAND_HEX
        );
    };
    /** The colour in use, also when the institute picked it by hand. */
    const getBrandHex = () =>
        themeData.themes.find((theme) => theme.code === primaryColor)?.colors['primary-500'] ||
        sixDigitHex(primaryColor) ||
        DEFAULT_BRAND_HEX;
    // Apply CSS variables when primary color changes
    useEffect(() => {
        // Find the theme in our JSON data by code
        const theme = themeData.themes.find((t) => t.code === primaryColor);

        if (theme && theme.colors) {
            // A preset supplies its base colour; the tints and the deeper text and
            // button tones come from the same curve as a custom colour (theme-ramp.ts).
            const hex = theme.colors['primary-500'];
            const [h, s, l] = convert.hex.hsl(hex.replace('#', ''));
            const ownColour = !sameHex(hex, DEFAULT_BRAND_HEX);
            applyBrand(document.documentElement.style, [h, s, l]);

            // Nav role (sidebar/rail): saved colours, the institute's own colour, or the house rail.
            applyNavRoles([h, s, l], ownColour);
            rememberBrand(hex, ownColour);
            // Institute-authored page canvas, if any.
            applyBackgroundRole();
            applyInstituteFont();

            // Store the theme selection
            localStorage.setItem('theme-code', primaryColor);
        } else if (primaryColor.startsWith('#')) {
            // Custom institute brand hex (color picker).
            const [h, s, l] = convert.hex.hsl(primaryColor.replace('#', ''));
            const ownColour = !sameHex(primaryColor, DEFAULT_BRAND_HEX);
            applyBrand(document.documentElement.style, [h, s, l]);

            applyNavRoles([h, s, l], ownColour);
            rememberBrand(sixDigitHex(primaryColor) ?? primaryColor, ownColour);
            applyBackgroundRole();
            applyInstituteFont();

            // Store the custom color
            localStorage.setItem('theme-custom-color', primaryColor);
            localStorage.removeItem('theme-code');
        }
    }, [primaryColor, applied]);

    // Initialize theme from localStorage if available
    useEffect(() => {
        const instituteId = getInstituteId();

        // Check if institute ID matches and set holistic theme
        if (instituteId === HOLISTIC_INSTITUTE_ID) {
            setColour('holistic');
            return;
        }

        // Only check localStorage if not the specific institute
        const savedThemeCode = localStorage.getItem('theme-code');
        const savedCustomColor = localStorage.getItem('theme-custom-color');

        if (savedThemeCode) {
            setColour(savedThemeCode);
        } else if (savedCustomColor) {
            setColour(savedCustomColor);
        }
    }, [primaryColor]);

    return (
        <ThemeContext.Provider
            value={{ primaryColor, setPrimaryColor, getPrimaryColorCode, getBrandHex }}
        >
            {children}
        </ThemeContext.Provider>
    );
}

export const useTheme = () => useContext(ThemeContext);

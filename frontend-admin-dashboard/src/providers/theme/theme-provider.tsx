'use client';

import type React from 'react';
import { createContext, useContext, useEffect, useState } from 'react';
import convert from 'color-convert';
import themeData from '@/constants/themes/theme.json';
import { getInstituteId } from '@/constants/helper';
import { HOLISTIC_INSTITUTE_ID } from '@/constants/urls';
import {
    THEME_ROLE_SETTINGS_KEY,
    type NavRoleColors,
    type ThemeRoleSettings,
} from '@/types/theme-role-settings';
import { applyBrand, hslVar } from '@/lib/theme-ramp';
import { resolveFontStack } from '@/utils/font';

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
        return;
    }

    try {
        const [h, s, l] = convert.hex.hsl(background.replace('#', ''));
        root.style.setProperty('--background', hslVar([h, s, l]));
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

// Applies the `nav` role (rail surface, hover, active, active-text, text) when the
// institute has saved one (THEME_SETTING). Without one the house rail from look.css
// stands: ink, with the institute's brand colour on the open section only.
const NAV_VARS: Record<keyof NavRoleColors, string> = {
    surface: '--nav-surface',
    surfaceHover: '--nav-surface-hover',
    active: '--nav-active',
    activeText: '--nav-active-text',
    text: '--nav-text',
};

const applyNavRoles = () => {
    let nav: NavRoleColors | undefined;
    try {
        const raw = localStorage.getItem(THEME_ROLE_SETTINGS_KEY);
        const parsed: ThemeRoleSettings | null = raw ? JSON.parse(raw) : null;
        nav = parsed?.roles?.nav;
    } catch {
        nav = undefined;
    }

    const root = document.documentElement;
    (Object.keys(NAV_VARS) as (keyof NavRoleColors)[]).forEach((role) => {
        const hex = nav?.[role];
        root.style.removeProperty(NAV_VARS[role]);
        if (!hex) return;
        try {
            const [h, s, l] = convert.hex.hsl(hex.replace('#', ''));
            root.style.setProperty(NAV_VARS[role], hslVar([h, s, l]));
        } catch {
            // ignore malformed institute-authored hex
        }
    });
};

type ThemeContextType = {
    primaryColor: string;
    setPrimaryColor: (color: string) => void;
    getPrimaryColorCode: () => string;
};

const ThemeContext = createContext<ThemeContextType>({
    primaryColor: 'primary', // Store the theme code instead of hex
    setPrimaryColor: () => {},
    getPrimaryColorCode: () => '#ED7424',
});

export function ThemeProvider({ children }: { children: React.ReactNode }) {
    const [primaryColor, setPrimaryColor] = useState(() => {
        try {
            const saved = typeof window !== 'undefined' ? localStorage.getItem('theme-code') : null;
            return saved || 'primary';
        } catch {
            return 'primary';
        }
    }); // Default theme code

    const getPrimaryColorCode = () => {
        return (
            themeData.themes.find((theme) => theme.code === primaryColor)?.colors['primary-500'] ||
            '#ED7424'
        );
    };
    // Apply CSS variables when primary color changes
    useEffect(() => {
        // Find the theme in our JSON data by code
        const theme = themeData.themes.find((t) => t.code === primaryColor);

        if (theme && theme.colors) {
            // A preset supplies its base colour; the tints and the deeper text and
            // button tones come from the same curve as a custom colour (theme-ramp.ts).
            const [h, s, l] = convert.hex.hsl(theme.colors['primary-500'].replace('#', ''));
            applyBrand(document.documentElement.style, [h, s, l]);

            // Nav role (sidebar/rail): the institute's own, or the house rail.
            applyNavRoles();
            // Institute-authored page canvas, if any.
            applyBackgroundRole();
            applyInstituteFont();

            // Store the theme selection
            localStorage.setItem('theme-code', primaryColor);
        } else if (primaryColor.startsWith('#')) {
            // Custom institute brand hex (color picker).
            const [h, s, l] = convert.hex.hsl(primaryColor.replace('#', ''));
            applyBrand(document.documentElement.style, [h, s, l]);

            applyNavRoles();
            applyBackgroundRole();
            applyInstituteFont();

            // Store the custom color
            localStorage.setItem('theme-custom-color', primaryColor);
            localStorage.removeItem('theme-code');
        }
    }, [primaryColor]);

    // Initialize theme from localStorage if available
    useEffect(() => {
        const instituteId = getInstituteId();

        // Check if institute ID matches and set holistic theme
        if (instituteId === HOLISTIC_INSTITUTE_ID) {
            setPrimaryColor('holistic');
            return;
        }

        // Only check localStorage if not the specific institute
        const savedThemeCode = localStorage.getItem('theme-code');
        const savedCustomColor = localStorage.getItem('theme-custom-color');

        if (savedThemeCode) {
            setPrimaryColor(savedThemeCode);
        } else if (savedCustomColor) {
            setPrimaryColor(savedCustomColor);
        }
    }, [primaryColor]);

    return (
        <ThemeContext.Provider value={{ primaryColor, setPrimaryColor, getPrimaryColorCode }}>
            {children}
        </ThemeContext.Provider>
    );
}

export const useTheme = () => useContext(ThemeContext);

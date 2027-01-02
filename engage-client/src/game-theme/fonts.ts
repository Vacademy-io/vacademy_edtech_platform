/**
 * Per-theme web fonts. One <link> per theme (only the families not loaded yet), each family
 * injected once per page, display=swap so text renders at once in the system fallback.
 *
 * SYNCED FILE (see themes.ts header).
 */
import type { GameThemeId } from './themes';

type FontFamily = 'Fredoka' | 'Poppins' | 'Barlow Condensed' | 'Baloo 2' | 'Nunito' | 'Atkinson Hyperlegible' | 'Mukta';

const FAMILY_AXES: Record<FontFamily, string> = {
    Fredoka: 'wght@500;600;700',
    Poppins: 'wght@500;600;700;800',
    'Barlow Condensed': 'wght@500;600;700;800',
    'Baloo 2': 'wght@500;600;700;800',
    Nunito: 'wght@400;600;700;800;900',
    'Atkinson Hyperlegible': 'wght@400;700',
    // Devanagari (and Latin) body text for every theme.
    Mukta: 'wght@400;500;600;700',
};

const THEME_FAMILIES: Record<GameThemeId, FontFamily[]> = {
    block_party: ['Nunito', 'Mukta'],
    arcade_pop: ['Fredoka', 'Nunito', 'Mukta'],
    prime_time: ['Poppins', 'Mukta'],
    boundary_night: ['Barlow Condensed', 'Mukta'],
    utsav_lights: ['Baloo 2', 'Mukta'],
    monsoon_calm: ['Nunito', 'Mukta'],
    clarity: ['Atkinson Hyperlegible', 'Mukta'],
};

const injected = new Set<FontFamily>();

export function ensureGameThemeFonts(themeId: GameThemeId): void {
    if (typeof document === 'undefined' || !document.head) return;
    const wanted = (THEME_FAMILIES[themeId] ?? []).filter((f) => !injected.has(f));
    if (wanted.length === 0) return;
    const query = wanted
        .map((f) => `family=${encodeURIComponent(f).replace(/%20/g, '+')}:${FAMILY_AXES[f]}`)
        .join('&');
    const href = `https://fonts.googleapis.com/css2?${query}&display=swap`;
    wanted.forEach((f) => injected.add(f));
    if (document.head.querySelector(`link[data-game-theme-fonts="${themeId}"]`)) return;
    const link = document.createElement('link');
    link.rel = 'stylesheet';
    link.href = href;
    link.crossOrigin = 'anonymous';
    link.setAttribute('data-game-theme-fonts', themeId);
    document.head.appendChild(link);
}

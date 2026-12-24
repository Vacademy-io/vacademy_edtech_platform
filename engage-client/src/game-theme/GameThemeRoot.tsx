/**
 * Wraps a themed area: sets data-game-theme, loads the theme fonts once, and adds
 * gt-reduced-motion when asked (prop), when the theme wants it (clarity) or when the OS
 * prefers reduced motion. Variants: add className "gt-light" (clarity) or "gt-dark"
 * (monsoon_calm).
 *
 * SYNCED FILE (see themes.ts header).
 */
import { useEffect, useSyncExternalStore } from 'react';
import type { JSX, ReactNode } from 'react';
import './game-theme.css';
import { ensureGameThemeFonts } from './fonts';
import { resolveGameTheme } from './themes';

const QUERY = '(prefers-reduced-motion: reduce)';

function subscribeReducedMotion(onChange: () => void): () => void {
    if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return () => {};
    const mql = window.matchMedia(QUERY);
    if (typeof mql.addEventListener === 'function') {
        mql.addEventListener('change', onChange);
        return () => mql.removeEventListener('change', onChange);
    }
    // Safari < 14
    mql.addListener(onChange);
    return () => mql.removeListener(onChange);
}

function readReducedMotion(): boolean {
    if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false;
    return window.matchMedia(QUERY).matches;
}

function serverReducedMotion(): boolean {
    return false;
}

export function usePrefersReducedMotion(): boolean {
    return useSyncExternalStore(subscribeReducedMotion, readReducedMotion, serverReducedMotion);
}

export function GameThemeRoot(props: {
    themeId?: string | null;
    className?: string;
    reducedMotion?: boolean;
    children: ReactNode;
}): JSX.Element {
    const { themeId, className, reducedMotion, children } = props;
    const theme = resolveGameTheme(themeId);
    const prefersReduced = usePrefersReducedMotion();
    const reduced = theme.reducedMotionByDefault || prefersReduced || reducedMotion === true;

    useEffect(() => {
        ensureGameThemeFonts(theme.id);
    }, [theme.id]);

    const cls = ['gt-root', reduced ? 'gt-reduced-motion' : '', className ?? ''].filter(Boolean).join(' ');
    return (
        <div className={cls} data-game-theme={theme.id} data-game-dark={theme.dark ? 'true' : 'false'}>
            {children}
        </div>
    );
}

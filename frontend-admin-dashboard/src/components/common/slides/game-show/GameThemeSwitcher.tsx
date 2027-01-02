/**
 * Live theme switcher for the stage (themed). The caller does the network call
 * (POST /game/theme) in onChange and updates `value` when it succeeds.
 * variant 'compact' (default): one chip that opens the list upwards (for a corner);
 * 'row': all themes as chips.
 */
import { useEffect, useRef, useState } from 'react';
import { GAME_THEME_LIST, resolveGameTheme } from '../game-theme';
import type { GameThemeId } from '../game-theme';

export interface GameThemeSwitcherProps {
    value?: string | null;
    onChange: (themeId: GameThemeId) => Promise<void> | void;
    variant?: 'compact' | 'row';
    className?: string;
    label?: string;
}

export function GameThemeSwitcher({
    value,
    onChange,
    variant = 'compact',
    className,
    label = 'Theme',
}: GameThemeSwitcherProps) {
    const current = resolveGameTheme(value);
    const [pending, setPending] = useState<GameThemeId | null>(null);
    const [open, setOpen] = useState(false);
    const rootRef = useRef<HTMLDivElement>(null);

    useEffect(() => {
        if (!open) return undefined;
        const onDown = (e: PointerEvent) => {
            if (rootRef.current && !rootRef.current.contains(e.target as Node)) setOpen(false);
        };
        const onKey = (e: KeyboardEvent) => {
            if (e.key === 'Escape') setOpen(false);
        };
        window.addEventListener('pointerdown', onDown);
        window.addEventListener('keydown', onKey);
        return () => {
            window.removeEventListener('pointerdown', onDown);
            window.removeEventListener('keydown', onKey);
        };
    }, [open]);

    const pick = async (id: GameThemeId) => {
        setOpen(false);
        if (id === current.id || pending) return;
        setPending(id);
        try {
            await onChange(id);
        } finally {
            setPending(null);
        }
    };

    const chips = GAME_THEME_LIST.map((theme) => (
        <button
            key={theme.id}
            type="button"
            className={`gt-chip gs-theme-chip${theme.id === current.id ? ' is-accent' : ''}`}
            aria-pressed={theme.id === current.id}
            disabled={pending !== null}
            title={theme.tagline}
            onClick={() => void pick(theme.id)}
        >
            {pending === theme.id ? '…' : theme.name}
        </button>
    ));

    if (variant === 'row') {
        return (
            <div className={['gs-theme-switcher', className ?? ''].filter(Boolean).join(' ')} role="group" aria-label={label}>
                <span className="gt-muted gs-hint">{label}</span>
                {chips}
            </div>
        );
    }

    return (
        <div ref={rootRef} className={['gs-theme-compact', className ?? ''].filter(Boolean).join(' ')}>
            <button
                type="button"
                className="gt-chip gs-theme-chip"
                aria-haspopup="true"
                aria-expanded={open}
                disabled={pending !== null}
                onClick={() => setOpen((o) => !o)}
            >
                <span aria-hidden="true">🎨</span> {pending ? 'Switching…' : current.name}
            </button>
            {open ? (
                <div className="gt-surface gs-theme-menu" role="group" aria-label={label}>
                    {chips}
                </div>
            ) : null}
        </div>
    );
}

/**
 * Panel-side helpers for Game Show sessions (game_mode GAME_SHOW). The stage itself is the
 * shared one in src/components/common/slides/game-show; this file only adapts it to the
 * panel build.
 */
import { useEffect } from 'react';
import { unlockStageSound } from '@/components/common/slides/game-show/gameSound';

/**
 * Tailwind utilities the shared game-show / game-theme components use and nothing else in
 * the panel graph does. tailwind.panel.config.mjs scans only src/panel (plus a few named
 * shared files), so they are listed here to land in the panel CSS. Drop this once that
 * config also scans src/components/common/slides/game-show and game-theme.
 */
export const SHARED_GAME_SHOW_UTILITIES =
    'border-neutral-200 items-baseline list-none min-w-20 mt-1 sm:grid-cols-2';

/**
 * Put on the element around a GameLobby / GameStageFrame: the shared theme chip (37 px) and
 * sound toggle (44 px) grow to 48 px touch targets on the board. Neither gt-* rule sets a
 * min-height that this would fight (the toggle's min-block-size loses on specificity).
 */
export const STAGE_TOUCH_TARGETS = '[&_.gs-theme-chip]:min-h-12 [&_.gt-sound-toggle]:min-h-12';

/**
 * Audio unlocks only inside a user gesture. The Create tap unlocks it for a new session;
 * after a refresh or a resume, the next tap or key anywhere does (big-screen device).
 */
export function useUnlockStageSoundOnGesture(themeId: string | null | undefined): void {
    useEffect(() => {
        const onGesture = () => unlockStageSound(themeId);
        window.addEventListener('pointerdown', onGesture, { once: true });
        window.addEventListener('keydown', onGesture, { once: true });
        return () => {
            window.removeEventListener('pointerdown', onGesture);
            window.removeEventListener('keydown', onGesture);
        };
    }, [themeId]);
}

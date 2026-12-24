/**
 * Themed big-screen frame: GameThemeRoot + GameBackground (stage) + overscan safe area +
 * sound controls in a corner + sound captions (always on Clarity, or when `captions`).
 * Fills its positioned parent. Children are laid out in a flex column.
 */
import { MotionConfig } from 'framer-motion';
import type { ReactNode } from 'react';
import {
    GameBackground,
    GameSoundControls,
    GameThemeRoot,
    resolveGameTheme,
    usePrefersReducedMotion,
} from '../game-theme';
import { useGameCaption } from './gameSound';
import './game-show.css';

export interface GameStageFrameProps {
    themeId?: string | null;
    children: ReactNode;
    /** Background energy (hype on podium, calm on reveal). Default normal. */
    intensity?: 'calm' | 'normal' | 'hype';
    /** Sound controls in the bottom-start corner. Default true. */
    showSoundControls?: boolean;
    /** Show sound captions on every theme (Clarity always shows them). */
    captions?: boolean;
    /** Extra tools in the bottom-end corner (e.g. the compact theme switcher). */
    cornerTools?: ReactNode;
    /** Force reduced motion (otherwise theme default + OS setting). */
    reducedMotion?: boolean;
    /** Extra class on the theme root: 'gt-light' (Clarity) / 'gt-dark' (Monsoon). */
    variantClassName?: string;
    className?: string;
}

/** True when the stage should not animate (theme default, OS setting or forced). */
export function useStageReducedMotion(themeId?: string | null, forced?: boolean): boolean {
    const prefers = usePrefersReducedMotion();
    return forced === true || prefers || resolveGameTheme(themeId).reducedMotionByDefault;
}

function GameCaptionLine() {
    const caption = useGameCaption();
    if (!caption) return null;
    return (
        <div className="gs-caption" aria-live="polite">
            <span key={caption.seq} className="gt-chip">
                <span aria-hidden="true">🔊</span> {caption.text}
            </span>
        </div>
    );
}

export function GameStageFrame({
    themeId,
    children,
    intensity = 'normal',
    showSoundControls = true,
    captions,
    cornerTools,
    reducedMotion,
    variantClassName,
    className,
}: GameStageFrameProps) {
    const theme = resolveGameTheme(themeId);
    const reduced = useStageReducedMotion(theme.id, reducedMotion);
    const rootClass = ['gs-frame', variantClassName ?? '', className ?? ''].filter(Boolean).join(' ');
    return (
        <GameThemeRoot themeId={theme.id} reducedMotion={reduced} className={rootClass}>
            <GameBackground themeId={theme.id} variant="stage" intensity={intensity} reducedMotion={reduced} />
            <MotionConfig reducedMotion={reduced ? 'always' : 'never'}>
                <div className="gs-safe">{children}</div>
            </MotionConfig>
            {showSoundControls ? (
                <div className="gs-corner gs-corner-bottom-start">
                    <GameSoundControls showMusic />
                </div>
            ) : null}
            {cornerTools ? <div className="gs-corner gs-corner-bottom-end">{cornerTools}</div> : null}
            {captions || theme.id === 'clarity' ? <GameCaptionLine /> : null}
        </GameThemeRoot>
    );
}

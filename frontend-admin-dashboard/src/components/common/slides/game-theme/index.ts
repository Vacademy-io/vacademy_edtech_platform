/**
 * Game Show theme + sound engine (contract: scratchpad/game_show_contract.md §2).
 *
 * SYNCED FOLDER: canonical copy lives in
 *   frontend-admin-dashboard/src/components/common/slides/game-theme/
 * with a byte-identical copy in engage-client/src/game-theme/. Edit the admin copy, then run
 *   node scripts/check-game-theme-sync.mjs --fix
 * React 18 + 19, no npm deps, no Tailwind, relative imports only.
 *
 * Quick start
 *   <GameThemeRoot themeId={theme} className="…layout…">          // fonts + tokens + reduced motion
 *     <GameBackground themeId={theme} variant="stage" />           // or "phone"
 *     <button className={`gt-tile gt-tile-${i} ${state}`}>          // is-selected | is-correct | …
 *       <span className="gt-tile-glyph"><GameGlyph glyph={OPTION_GLYPHS[i]} /></span>
 *       <span className="gt-tile-letter">{optionLetter(i)}</span>
 *       <span className="gt-tile-text">{text}</span>
 *     </button>
 *     <GameConfetti themeId={theme} fire={burstCount} />
 *   </GameThemeRoot>
 *
 * Sound
 *   const engine = GameSoundEngine.get();
 *   onClick={() => engine.unlock()}           // inside the Start / Join gesture
 *   engine.setTheme(theme);                   // follow THEME_CHANGED
 *   engine.setMusic('lobby' | 'question' | 'podium' | null); engine.setIntensity(0..1);
 *   engine.play('correct');                   // play('streak', { intensity: streak })
 *   <GameSoundControls showMusic />           // mute + sliders, persisted ('vgame_sound_v1')
 */

export type { GameThemeId, GameCopy, GameTheme } from './themes';
export { DEFAULT_GAME_THEME, GAME_THEMES, GAME_THEME_LIST, resolveGameTheme, isGameThemeId } from './themes';

export type { GlyphId } from './glyphs';
export { OPTION_GLYPHS, optionLetter, optionGlyph, glyphName, GameGlyph } from './glyphs';

export { GameThemeRoot, usePrefersReducedMotion } from './GameThemeRoot';
export { GameBackground } from './GameBackground';
export { GameConfetti } from './GameConfetti';
export { ensureGameThemeFonts } from './fonts';

export type { GameAvatar, GameAvatarCategory, GameAvatarBackground, ParsedAvatar } from './avatars';
export {
    GAME_AVATAR_CATEGORIES,
    GAME_AVATARS,
    GAME_AVATAR_BACKGROUNDS,
    parseAvatar,
    makeAvatarId,
    avatarEmoji,
    randomAvatarId,
    randomNickname,
    prepareAvatarImage,
    getGameAvatar,
    isAvatarBackground,
} from './avatars';
export { GameAvatarView } from './GameAvatarView';

export type { HapticKind } from './haptics';
export { haptic } from './haptics';

export type { GameMoment, GameMusic, GameSoundSettings, GameSoundConfig, GameSoundDevice } from './sound/types';
export { GAME_MOMENTS, GAME_MOMENT_CAPTIONS } from './sound/types';
export type { GameSoundSnapshot } from './sound/engine';
export { GameSoundEngine, GAME_SOUND_STORAGE_KEY } from './sound/engine';
export { useGameSound, useGameSoundSnapshot } from './sound/useGameSound';
export { GameSoundControls } from './sound/GameSoundControls';

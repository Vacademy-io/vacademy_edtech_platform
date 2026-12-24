/**
 * Game Show presenter (big screen), reusable by the web presenter and the classroom panel.
 * Contract: scratchpad/game_show_contract.md §4. Theme + sound engine: ../game-theme.
 *
 * Surface checklist:
 *   options  <GameShowOptionsFields value onChange/> + load/saveGameShowSettings(deckId) +
 *            gameShowCreateFields(settings) merged into the create payload; call
 *            unlockStageSound(theme_id) inside the Start Live click.
 *   lobby    <GameLobby players joinCode joinUrl onStart onThemeChange onResetAvatar .../>
 *   live     <GameStageFrame themeId cornerTools={<GameThemeSwitcher/>}> around
 *              question slide: <GameQuestionFlow key={slideId} api question timing serverNow
 *                               answerCount scoreboardEachQuestion isLastQuestion onNext onShowPodium/>
 *              podium:         <GamePodium podium onEndSession/>
 *              other slides:   the surface's own slide renderer
 *   api      createGameShowApi({ baseUrl, sessionId, http, headers }) (presenter key header)
 *   clock    one ServerClock per session: sample(server_time | serverTime, receivedAt)
 */
export * from './types';
export * from './gameShowApi';
export * from './gameShowModel';
export * from './gameSound';
export { GameStageFrame, useStageReducedMotion } from './GameStageFrame';
export type { GameStageFrameProps } from './GameStageFrame';
export { GameThemeSwitcher } from './GameThemeSwitcher';
export type { GameThemeSwitcherProps } from './GameThemeSwitcher';
export { GameLobby } from './GameLobby';
export type { GameLobbyProps } from './GameLobby';
export { GameQuestionStage } from './GameQuestionStage';
export type { GameCloseReason, GameQuestionStageProps } from './GameQuestionStage';
export { GameReveal } from './GameReveal';
export type { GameRevealProps, GameWordCloudWord } from './GameReveal';
export { GameScoreboard } from './GameScoreboard';
export type { GameScoreboardProps } from './GameScoreboard';
export { GamePodium } from './GamePodium';
export type { GamePodiumHandle, GamePodiumProps } from './GamePodium';
export { GameQuestionFlow } from './GameQuestionFlow';
export type { GameQuestionFlowHandle, GameQuestionFlowProps } from './GameQuestionFlow';
export { GameShowOptionsFields, GameThemeSwatch } from './GameShowOptionsFields';
export type { GameShowOptionsFieldsProps } from './GameShowOptionsFields';
export { RichText } from './RichText';

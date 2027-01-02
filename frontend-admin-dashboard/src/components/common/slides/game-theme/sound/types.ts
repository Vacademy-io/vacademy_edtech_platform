/**
 * Sound engine public types.
 *
 * SYNCED FILE (see ../themes.ts header).
 */

export type GameMoment =
    | 'join'
    | 'countdown_tick'
    | 'go'
    | 'tick'
    | 'last5_tick'
    | 'lock_in'
    | 'all_answered'
    | 'time_up'
    | 'reveal'
    | 'correct'
    | 'wrong'
    | 'no_answer'
    | 'streak'
    | 'rank_up'
    | 'scoreboard'
    | 'podium_roll'
    | 'podium_hit_3'
    | 'podium_hit_2'
    | 'podium_hit_1'
    | 'theme_switch';

export type GameMusic = 'lobby' | 'question' | 'podium' | null;

/** 0..1 volumes; persisted per device in localStorage 'vgame_sound_v1'. */
export interface GameSoundSettings {
    muted: boolean;
    musicVolume: number;
    sfxVolume: number;
}

/** Where this device sits. 'auto' = phone when the pointer is coarse and the screen is small. */
export type GameSoundDevice = 'auto' | 'stage' | 'phone';

export interface GameSoundConfig {
    device: GameSoundDevice;
    /** Allow music loops on phones (remote classes where phones carry the sound). Default false. */
    phoneMusic: boolean;
    /** Opt in to the quiet themes' optional beds (monsoon_calm rain + kalimba, clarity soft pad). Default false, persisted. */
    calmMusic: boolean;
}

export const GAME_MOMENTS: GameMoment[] = [
    'join',
    'countdown_tick',
    'go',
    'tick',
    'last5_tick',
    'lock_in',
    'all_answered',
    'time_up',
    'reveal',
    'correct',
    'wrong',
    'no_answer',
    'streak',
    'rank_up',
    'scoreboard',
    'podium_roll',
    'podium_hit_3',
    'podium_hit_2',
    'podium_hit_1',
    'theme_switch',
];

/** On-screen captions for sounds (Clarity shows "🔊 Time's up" next to the sound). */
export const GAME_MOMENT_CAPTIONS: Record<GameMoment, string> = {
    join: 'Someone joined',
    countdown_tick: 'Countdown',
    go: 'Go',
    tick: 'Tick',
    last5_tick: '5 seconds left',
    lock_in: 'Answer locked',
    all_answered: 'Everyone answered',
    time_up: "Time's up",
    reveal: 'Answer revealed',
    correct: 'Correct',
    wrong: 'Not correct',
    no_answer: 'No answer',
    streak: 'Streak',
    rank_up: 'Moved up',
    scoreboard: 'Scoreboard',
    podium_roll: 'Drum roll',
    podium_hit_3: 'Third place',
    podium_hit_2: 'Second place',
    podium_hit_1: 'First place',
    theme_switch: 'Theme changed',
};

/**
 * Game Show themes: data only (names, copy packs, flags). Visuals live in
 * game-theme.css (keyed by data-game-theme), sounds in sound/packs.ts.
 *
 * SYNCED FILE: canonical copy in frontend-admin-dashboard/src/components/common/slides/game-theme/,
 * byte-identical copy in engage-client/src/game-theme/. Check: node scripts/check-game-theme-sync.mjs
 */

export type GameThemeId = 'block_party' | 'arcade_pop' | 'prime_time' | 'boundary_night' | 'utsav_lights' | 'monsoon_calm' | 'clarity';

export const DEFAULT_GAME_THEME: GameThemeId = 'prime_time';

export interface GameCopy {
    lobbyTitle: string;
    lobbySubtitle: string;
    getReady: string;
    go: string;
    timeUp: string;
    allAnswered: string;
    correct: string;
    partial: string;
    wrong: string;
    noAnswer: string;
    unscored: string;
    lockedIn: string[];
    waiting: string[];
    scoreboardTitle: string;
    podiumTitle: string;
    /** [third, second, first] intro lines */
    podiumPlaces: [string, string, string];
    /** null below 2 */
    streakLabel: (streak: number) => string | null;
}

export interface GameTheme {
    id: GameThemeId;
    name: string;
    tagline: string;
    dark: boolean;
    reducedMotionByDefault: boolean;
    copy: GameCopy;
}

const blockParty: GameTheme = {
    id: 'block_party',
    name: 'Block Party',
    tagline: 'Big solid answer blocks, a quiz-show stage and party beats.',
    dark: true,
    reducedMotionByDefault: false,
    copy: {
        lobbyTitle: 'The party starts soon!',
        lobbySubtitle: 'Find your name on the big screen.',
        getReady: 'Get set…',
        go: 'Go!',
        timeUp: "Time's up!",
        allAnswered: 'Everyone answered!',
        correct: 'Correct!',
        partial: 'Almost there!',
        wrong: 'Not this time',
        noAnswer: 'Too slow this time',
        unscored: 'Thanks! Your answer is in.',
        lockedIn: ['Quick fingers! 🔥', 'Locked in. Fingers crossed!', 'Nice and fast!', "That's the spirit!"],
        waiting: ['Waiting for the others…', 'Next question coming up…', 'Hold tight…'],
        scoreboardTitle: 'Scoreboard',
        podiumTitle: 'And the winners are…',
        podiumPlaces: ['In third place…', 'In second place…', 'And the winner is…'],
        streakLabel: (s) => (s >= 2 ? `🔥 ${s} in a row` : null),
    },
};

const arcadePop: GameTheme = {
    id: 'arcade_pop',
    name: 'Arcade Pop',
    tagline: 'Big bold buttons, bouncy shapes and arcade bleeps.',
    dark: true,
    reducedMotionByDefault: false,
    copy: {
        lobbyTitle: 'Press start!',
        lobbySubtitle: 'Join in. The game starts in a moment.',
        getReady: 'Ready…',
        go: 'GO!',
        timeUp: "Time's up!",
        allAnswered: 'All players in!',
        correct: 'Point scored!',
        partial: 'Half points!',
        wrong: 'Missed it!',
        noAnswer: 'No answer this level',
        unscored: 'Thanks for playing!',
        lockedIn: ['Button smashed!', 'Locked in. Fingers crossed!', 'Answer in. Nice move!', 'Got it! Hold tight…'],
        waiting: ['Waiting for the other players…', 'Loading the next level…', 'Hold tight…'],
        scoreboardTitle: 'High Scores',
        podiumTitle: 'Game over! Top players',
        podiumPlaces: ['Third place…', 'Second place…', 'And the top player is…'],
        streakLabel: (s) => (s >= 2 ? `Combo ×${s}` : null),
    },
};

const primeTime: GameTheme = {
    id: 'prime_time',
    name: 'Prime Time Studio',
    tagline: 'Spotlights, marquee lights and a buzzing studio crowd.',
    dark: true,
    reducedMotionByDefault: false,
    copy: {
        lobbyTitle: 'The stage is set!',
        lobbySubtitle: 'Join in and take your spot under the lights.',
        getReady: 'Get ready…',
        go: 'Go!',
        timeUp: "Time's up!",
        allAnswered: "Everyone's locked in!",
        correct: 'Correct!',
        partial: 'Partly right!',
        wrong: 'Not this time',
        noAnswer: 'No answer this round',
        unscored: 'Thanks for sharing!',
        lockedIn: [
            'Locked in. Nerves of steel.',
            'Answer is in. Cool as ever.',
            'Bold move. Let’s see…',
            'Locked and loaded!',
        ],
        waiting: [
            'Waiting for the others…',
            'The studio holds its breath…',
            'Results coming right up!',
        ],
        scoreboardTitle: 'Leaderboard',
        podiumTitle: 'And the winners are…',
        podiumPlaces: ['And in third place…', 'In second place…', 'And our champion is…'],
        streakLabel: (s) => (s >= 2 ? `On a roll ×${s} 🔥` : null),
    },
};

const boundaryNight: GameTheme = {
    id: 'boundary_night',
    name: 'Boundary Night',
    tagline: 'A floodlit night match with scoreboard tension.',
    dark: true,
    reducedMotionByDefault: false,
    copy: {
        lobbyTitle: 'Floodlights on!',
        lobbySubtitle: 'Take your guard. The match starts soon.',
        getReady: 'Take guard…',
        go: 'Play!',
        timeUp: 'Over!',
        allAnswered: 'Full house. Everyone has played!',
        correct: 'Nailed it!',
        partial: 'A quick single!',
        wrong: 'Not this ball',
        noAnswer: 'Dot ball. No answer',
        unscored: 'Thanks for playing that one!',
        lockedIn: [
            'Shot played!',
            'Third umpire is checking…',
            'Locked in at the crease.',
            'Eyes on the scoreboard…',
        ],
        waiting: ['Waiting for the rest of the side…', 'The crowd waits…', 'Hold your position…'],
        scoreboardTitle: 'Scoreboard',
        podiumTitle: 'Top of the table',
        podiumPlaces: ['In third…', 'Runner-up…', 'And top of the table…'],
        streakLabel: (s) => {
            if (s < 2) return null;
            if (s === 2) return 'Double!';
            if (s === 3) return 'Hat-trick!';
            if (s === 4) return 'Boundary! ×4';
            if (s === 5) return 'On fire ×5';
            if (s === 6) return 'Maximum! ×6';
            return `Unstoppable ×${s}`;
        },
    },
};

const utsavLights: GameTheme = {
    id: 'utsav_lights',
    name: 'Utsav Lights',
    tagline: 'Warm lights, marigolds and celebration.',
    dark: true,
    reducedMotionByDefault: false,
    copy: {
        lobbyTitle: 'Let the lights glow!',
        lobbySubtitle: 'Join the celebration. The quiz begins soon.',
        getReady: 'Lighting up…',
        go: 'Go!',
        timeUp: "Time's up!",
        allAnswered: 'Everyone is in. What a glow!',
        correct: 'Shining bright!',
        partial: 'Half the lamps lit!',
        wrong: 'Not quite. Next one is yours',
        noAnswer: 'Missed this one',
        unscored: 'Thank you for sharing!',
        lockedIn: [
            'Lighting the lamps…',
            'Your answer is glowing in!',
            'Locked in with sparkle.',
            'Marigolds crossed…',
        ],
        waiting: ['Waiting for everyone to join the glow…', 'Stringing up the lights…', 'Almost there…'],
        scoreboardTitle: 'Glow Board',
        podiumTitle: 'The brightest stars',
        podiumPlaces: ['In third place, shining bright…', 'In second place…', 'And glowing brightest of all…'],
        streakLabel: (s) => (s >= 2 ? `${s} lamps lit ✨` : null),
    },
};

const monsoonCalm: GameTheme = {
    id: 'monsoon_calm',
    name: 'Monsoon Calm',
    tagline: 'Quiet focus with soft rain. No hype.',
    dark: false,
    reducedMotionByDefault: false,
    copy: {
        lobbyTitle: 'Settle in',
        lobbySubtitle: 'We will start in a moment. Take a breath.',
        getReady: 'Next question',
        go: 'Begin',
        timeUp: 'Time',
        allAnswered: 'Everyone has answered',
        correct: 'Correct',
        partial: 'Partly correct',
        wrong: 'Not this time',
        noAnswer: 'No answer recorded',
        unscored: 'Response recorded',
        lockedIn: ['Answer saved.', 'Got it. Nice and steady.', 'Saved. Relax for a moment.'],
        waiting: ['Waiting for others…', 'A quiet moment…', 'Results soon.'],
        scoreboardTitle: 'Standings',
        podiumTitle: "Today's top three",
        podiumPlaces: ['Third', 'Second', 'First'],
        streakLabel: (s) => (s >= 2 ? `Flow ×${s}` : null),
    },
};

const clarity: GameTheme = {
    id: 'clarity',
    name: 'Clarity',
    tagline: 'High contrast, large text, no motion.',
    dark: true,
    reducedMotionByDefault: true,
    copy: {
        lobbyTitle: 'Welcome',
        lobbySubtitle: 'The quiz will start soon.',
        getReady: 'Get ready',
        go: 'Start',
        timeUp: 'Time is up',
        allAnswered: 'Everyone has answered',
        correct: 'Correct',
        partial: 'Partly correct',
        wrong: 'Not correct',
        noAnswer: 'No answer',
        unscored: 'Answer received',
        lockedIn: ['Answer received.'],
        waiting: ['Waiting for other players.'],
        scoreboardTitle: 'Scores',
        podiumTitle: 'Top 3',
        podiumPlaces: ['Third place', 'Second place', 'First place'],
        streakLabel: (s) => (s >= 2 ? `Streak: ${s}` : null),
    },
};

export const GAME_THEMES: Record<GameThemeId, GameTheme> = {
    block_party: blockParty,
    arcade_pop: arcadePop,
    prime_time: primeTime,
    boundary_night: boundaryNight,
    utsav_lights: utsavLights,
    monsoon_calm: monsoonCalm,
    clarity,
};

/** Picker order. */
export const GAME_THEME_LIST: GameTheme[] = [blockParty, arcadePop, primeTime, boundaryNight, utsavLights, monsoonCalm, clarity];

export function isGameThemeId(id: unknown): id is GameThemeId {
    return typeof id === 'string' && Object.prototype.hasOwnProperty.call(GAME_THEMES, id);
}

/** Unknown / empty ids fall back to the default theme (same rule as the server). */
export function resolveGameTheme(id?: string | null): GameTheme {
    return isGameThemeId(id) ? GAME_THEMES[id] : GAME_THEMES[DEFAULT_GAME_THEME];
}

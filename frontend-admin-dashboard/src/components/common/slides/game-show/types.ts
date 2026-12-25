/**
 * Game Show presenter types (contract: scratchpad/game_show_contract.md §1, §4, §5).
 * Wire payloads keep the server's snake_case names.
 *
 * Surface-agnostic: used by the web presenter (components/common/slides) and the classroom
 * panel (panel/volt). No React, no app imports.
 */
import type { GameThemeId } from '../game-theme';

export type GameMode = 'CLASSIC' | 'GAME_SHOW';
export type GameStreakMode = 'OFF' | 'SMALL' | 'SPICY';
/** Phase of the current question slide (null on other slides, before start and in CLASSIC). */
export type GamePhase = 'INTRO' | 'OPEN' | 'CLOSED' | 'REVEALED' | 'PODIUM';

/** Session settings sent on create (snake_case, all optional on the server). */
export interface GameShowSessionSettings {
    game_mode: GameMode;
    theme_id: GameThemeId;
    speed_scoring: boolean;
    streak_mode: GameStreakMode;
    /** 0..10; the options UI offers 0 / 3 / 5. */
    get_ready_seconds: number;
    /** Game Show: top 5 after every answer reveal. */
    scoreboard_each_question: boolean;
    /**
     * Seconds before the between-questions leaderboard opens by itself: after the answer
     * reveal (Game Show) or after time's up (Classic). 1..30; the options UI offers 3 / 5 / 10 / 15.
     */
    leaderboard_auto_seconds: number;
    /**
     * Classic's own "leaderboard after every question" choice (off by default, so Classic
     * stays as it was). Options UI only: the create payload sends it as scoreboard_each_question.
     */
    classic_scoreboard_each_question: boolean;
    phone_sounds: boolean;
    /** Phones show only the answer buttons on choice questions (question + options on the big screen). */
    phone_buttons_only: boolean;
    /** After each reveal phones show right / wrong and points. Off (tests, surveys): only "answer saved"; the end summary is unchanged. */
    phone_show_result: boolean;
    allow_custom_avatars: boolean;
}

/** A participant as the presenter stream sends it (ParticipantDto, snake_case). */
export interface GamePlayer {
    username: string;
    user_id?: string | null;
    name?: string | null;
    email?: string | null;
    status?: string | null;
    joined_at?: string | null;
    avatar?: string | null;
}

/** Presenter SSE `game_answer_count`. slide_id is null outside a live question slide. */
export interface GameAnswerCount {
    slide_id: string | null;
    answered: number;
    players: number;
}

export interface GameRevealRow {
    rank: number;
    name: string;
    avatar?: string | null;
    score: number;
    points: number;
    /** Positive = climbed. 0 on the first scored reveal. */
    rank_change: number;
    streak: number;
    /** How fast they answered this question, right or wrong. Null = no answer / unscored; absent on older servers. */
    time_ms?: number | null;
    /** CORRECT | PARTIAL | WRONG | NO_ANSWER | UNSCORED (absent on older servers). */
    result?: string | null;
}

/** HTTP response of POST /game/reveal (§1.7). Repeat calls return the cached payload. */
export interface GameRevealPayload {
    slide_id: string;
    question_number: number | null;
    total_questions: number;
    scored: boolean;
    correct_option_ids: string[];
    /** Display text of the right answer for number / one-word questions, else null. */
    correct_answer_text?: string | null;
    distribution: { option_id: string; count: number }[];
    answered_count: number;
    correct_count: number;
    total_players: number;
    fastest_correct: { name: string; avatar?: string | null; time_ms: number } | null;
    top: GameRevealRow[];
    streak_3_plus_count: number;
    biggest_climb: { name: string; avatar?: string | null; places: number } | null;
}

export interface GamePodiumEntry {
    rank: number;
    name: string;
    avatar?: string | null;
    score: number;
    correct_count: number;
    scored_questions: number;
    accuracy: number;
    best_streak: number;
}

/** HTTP response of POST /game/podium (§1.8). Idempotent. */
export interface GamePodiumPayload {
    /** false when the host chose "Leaderboard at the end: Do not show": show a wrap-up, no names. */
    ranks_shared?: boolean;
    entries: GamePodiumEntry[];
    players: number;
    questions: number;
    average_accuracy: number;
}

/** One attempt from GET /engage/admin/{sid}/slide/{slideId}/responses (fields we read). */
export interface GameSlideResponse {
    username: string;
    submitted_at?: number | null;
    response_data?: {
        selected_option_ids?: string[] | null;
        text_answer?: string | null;
    } | null;
}

export type GameQuestionKind = 'MCQS' | 'MCQM' | 'NUMERIC' | 'ONE_WORD' | 'LONG_ANSWER' | 'OTHER';

export interface GameStageOption {
    id: string;
    /** Rich text (HTML) from the question; sanitised before rendering. */
    html: string;
}

/** A question slide, normalised for the stage. Build it with toGameStageQuestion(). */
export interface GameStageQuestion {
    slideId: string;
    html: string;
    kind: GameQuestionKind;
    options: GameStageOption[];
    /** 1-based among question slides in deck order. */
    questionNumber: number;
    totalQuestions: number;
    /** Session timer (default_seconds_for_question); 0 = no time limit. */
    timeLimitSeconds: number;
}

/** What the stage knows about the server side of the current slide. */
export interface GameSlideTiming {
    slideId: string;
    /** Epoch ms (server clock) when answers open; null when unknown. */
    answerOpenAt: number | null;
    phase: GamePhase | null;
}

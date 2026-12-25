// src/types/index.ts

// ----- API Response Types -----
export interface TextContent {
    id: string | null;
    type: string; // e.g., "HTML"
    content: string;
}

export interface Option {
    id: string;
    preview_id: string | null;
    question_id: string;
    text: TextContent;
    media_id: string;
    option_order: number | null;
    created_on?: string;
    updated_on?: string;
}

export interface AddedQuestion {
    id: string;
    preview_id: string | null;
    section_id: string | null;
    question_order_in_section: number | null;
    text: TextContent;
    media_id: string;
    created_at: string;
    updated_at: string;
    question_response_type: string; // e.g., "OPTION", "TEXT_INPUT"
    question_type: string; // e.g., "MCQS", "SINGLE_CHOICE", "FREE_TEXT"
    access_level: string;
    // Answer keys and explanations are stripped from learner payloads by the server; never rely on them here.
    options_json: string | null; // JSON string
    evaluation_type: string;
    parent_rich_text_id: string | null;
    parent_rich_text: TextContent;
    default_question_time_mins: number | null;
    options: Option[];
    errors: any[];
    warnings: any[];
}

export enum SlideSourceType {
    Excalidraw = 'excalidraw',
    Question = 'question',
    // Add other types if backend supports, e.g., 'feedback' might use 'question' structure
}

export interface Slide {
    id: string;
    presentation_id: string | null;
    title: string;
    source_id: string; // For Excalidraw, this is the file ID
    source: SlideSourceType | string; // "excalidraw", "question"
    status: string | null;
    interaction_status: string;
    slide_order: number;
    default_time: number;
    content: string; // For Excalidraw, this is also the file ID. For Question, could be question_id or content_id.
    created_at: string | null;
    updated_at: string | null;
    added_question: AddedQuestion | null; // Present if source is "question"
    updated_question: AddedQuestion | null;
}

export interface PresentationSlides {
    id: string;
    title: string;
    description: string;
    cover_file_id: string;
    added_slides_count: number | null;
    added_slides: Slide[];
}

export interface SessionDetailsResponse {
    session_id: string;
    invite_code: string;
    session_status: 'INIT' | 'STARTED' | 'PAUSED' | 'ENDED' | 'CANCELLED' | 'LIVE' | 'FINISHED';
    can_join_in_between: boolean;
    show_results_at_last_slide: boolean;
    allow_learner_hand_raise: boolean;
    default_seconds_for_question: number;
    student_attempts: number;
    points_per_correct_answer: number;
    negative_marking_enabled: boolean;
    negative_marks_per_wrong_answer: number;
    slide_start_timestamp: number | null; // epoch millis when current slide was activated
    excalidraw_data: any | null; // Define if structure is known
    allow_after_start: boolean;
    slides: PresentationSlides;
    current_slide_index: number; // 0-based index for 'added_slides' array
    creation_time: string;
    start_time: string | null;
    end_time: string | null;
    server_time?: number; // epoch millis on the server when this payload was built
    participant_token?: string; // join response only: this participant's rejoin token
    // Game Show settings (learner view; absent on older servers = CLASSIC)
    game_mode?: GameMode | string;
    theme_id?: string;
    phone_sounds?: boolean;
    /** Game Show: choice questions show only the answer buttons on phones (question on the big screen). */
    phone_buttons_only?: boolean;
    /** Game Show: after the reveal phones show right / wrong (default true). */
    phone_show_result?: boolean;
    speed_scoring?: boolean;
    streak_mode?: GameStreakMode | string;
    get_ready_seconds?: number;
    allow_custom_avatars?: boolean;
}

export const ENDED_SESSION_STATUSES: ReadonlyArray<string> = ['FINISHED', 'ENDED', 'CANCELLED'];

export const isSessionEnded = (status: string | null | undefined): boolean =>
    !!status && ENDED_SESSION_STATUSES.includes(status.toUpperCase());

export interface JoinSessionPayload {
    username: string;
    status?: 'INIT' | string; // Default to 'INIT'
    participant_token?: string; // sent on rejoin so the server recognises the same person
    avatar?: string; // built-in avatar id ("tiger" or "tiger.sky"); never an img_ photo id
}

// ----- SSE Event Types -----
export interface SseEventData {
    message?: string;
    status?: SessionDetailsResponse['session_status']; // e.g., 'INIT', 'STARTED', 'SLIDE_CHANGE', 'ENDED', 'LIVE'
    type: 'SESSION_STATUS' | 'SLIDE_UPDATE' | 'SESSION_END' | 'ERROR' | string; // Backend specific event types
    currentSlideIndex?: number;
    totalSlides?: number;
    slideStartTimestamp?: number; // epoch millis when slide was activated
    defaultSecondsForQuestion?: number;
    serverTime?: number; // epoch millis on the server when the event was sent
    seq?: number; // per-session counter, +1 on every start/move; ignore events with a lower seq
    slide_data?: Slide; // If backend sends full slide data on change
    // Game Show only, on CURRENT_SLIDE (null on non-question slides)
    answer_open_at?: number | null; // epoch millis (server clock) when answers open
    question_number?: number | null; // 1-based among question slides in deck order
    total_questions?: number | null;
    game_phase?: GamePhase | null;
    // ... other potential fields from SSE
}

// ----- Excalidraw Types (Simplified for viewing) -----
export interface ExcalidrawElement {
    type: string;
    // ... other Excalidraw element properties
    [key: string]: any;
}

export interface ExcalidrawAppState {
    viewBackgroundColor?: string;
    // ... other Excalidraw AppState properties
    [key: string]: any;
}

export interface ExcalidrawSceneData {
    elements: readonly ExcalidrawElement[];
    appState?: ExcalidrawAppState;
    files?: Record<string, any>; // BinaryFiles
}


// ----- UI State & Props -----
export interface WordCloudWord {
    text: string;
    value: number;
}

// Anonymous live word cloud for LONG_ANSWER / ONE_WORD slides (GET .../word-cloud and SSE word_cloud_update)
export interface WordCloudSnapshot {
    slide_id: string;
    total_responses: number;
    words: WordCloudWord[];
}

export interface UserSession {
    username: string;
    inviteCode: string;
    sessionId: string;
    sessionData: SessionDetailsResponse | null;
    currentSlide: Slide | null;
    participantToken: string | null;
    sseStatus: 'connecting' | 'connected' | 'reconnecting' | 'disconnected' | 'error';
    error: string | null;
    clockOffsetMs: number; // server time minus local time; add to Date.now() for server time
    sessionReplaced: boolean; // this tab was replaced by another tab or device for the same name
    notJoined: boolean; // the server does not know this name + token (cleared storage, or someone else holds the name)
    wordCloud?: WordCloudSnapshot | null;
    game?: GameLearnerState; // Game Show events for this learner (AVATAR_RESET also arrives in CLASSIC)
}

// ----- Game Show (contract: game_mode GAME_SHOW; CLASSIC never uses these) -----

export type GameMode = 'CLASSIC' | 'GAME_SHOW';
export type GamePhase = 'INTRO' | 'OPEN' | 'CLOSED' | 'REVEALED' | 'PODIUM';
export type GameStreakMode = 'OFF' | 'SMALL' | 'SPICY';
/** ANSWERED: the host hid right / wrong on phones; this phone's answer was saved. */
export type GameResultKind = 'CORRECT' | 'PARTIAL' | 'WRONG' | 'NO_ANSWER' | 'UNSCORED' | 'ANSWERED';
export type GameMedal = 'GOLD' | 'SILVER' | 'BRONZE';

export interface GameNeighbour {
    name: string;
    gap: number; // plain points difference (0 when tied)
}

export interface GameQuestionClosedEvent {
    type: 'QUESTION_CLOSED';
    slide_id: string;
}

export interface GameQuestionResultEvent {
    type: 'QUESTION_RESULT';
    slide_id: string;
    question_number: number | null;
    scored: boolean;
    correct_option_ids: string[];
    correct_answer_text: string | null;
    result: GameResultKind;
    points: number;
    base_points: number;
    streak_bonus: number;
    streak: number;
    /** null when the host hid right / wrong on phones (results_hidden). */
    total_score: number | null;
    /** true when the host turned "Phones show right / wrong" off: no result, points, total or rank. */
    results_hidden?: boolean;
    /** false when the host chose "Leaderboard at the end: Do not show": rank, names and totals are null. */
    ranks_shared?: boolean;
    rank: number | null;
    rank_change: number | null; // positive = climbed
    total_players: number | null;
    ahead: GameNeighbour | null;
    behind: GameNeighbour | null;
}

export interface GameFinalEvent {
    type: 'GAME_FINAL';
    slide_id?: string | null; // the slide the podium was shown on
    ranks_shared?: boolean; // false: rank / total_players / medal are null
    rank: number | null;
    total_players: number | null;
    score: number;
    correct_count: number;
    scored_questions: number;
    accuracy: number; // 0..100
    best_streak: number;
    medal: GameMedal | null;
}

export interface GameThemeChangedEvent {
    type: 'THEME_CHANGED';
    theme_id: string;
}

export interface GameAvatarResetEvent {
    type: 'AVATAR_RESET';
    avatar: string;
}

/** SSE event name `game_event`. */
export type GameEvent =
    | GameQuestionClosedEvent
    | GameQuestionResultEvent
    | GameFinalEvent
    | GameThemeChangedEvent
    | GameAvatarResetEvent;

/** Game fields of the last CURRENT_SLIDE (valid only while slideIndex is the current index). */
export interface GameSlideInfo {
    slideIndex: number;
    answerOpenAt: number | null;
    questionNumber: number | null;
    totalQuestions: number | null;
    phase: GamePhase | null;
}

/**
 * A "visit" is one opening of a slide: `${slideId}@${slide_start_timestamp}`. Moving back to a
 * question reopens it with a new countdown (new start), so its old close/result no longer apply,
 * while a reconnect keeps the same start and therefore the same visit.
 */
export interface GameLearnerState {
    slide: GameSlideInfo | null;
    closed: { slideId: string; visitKey: string } | null;
    result: (GameQuestionResultEvent & { visitKey: string }) | null;
    final: (GameFinalEvent & { visitKey: string }) | null;
    avatarReset: { avatar: string; at: number } | null;
}

/** Learner leaderboard row (GET .../learner/{sessionId}/leaderboard); game fields only in GAME_SHOW. */
export interface LearnerLeaderboardEntry {
    rank: number;
    username: string;
    total_score: number;
    total_time_millis: number;
    correct_count: number;
    wrong_count: number;
    unanswered_count: number;
    total_mcq_questions: number;
    avatar?: string | null;
    best_streak?: number | null;
    scored_questions?: number | null;
}
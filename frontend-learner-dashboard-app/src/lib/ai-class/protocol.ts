/**
 * The AI class (a scheduled class given by the AI teacher to a whole batch):
 * every message that travels between a learner's device and the class.
 *
 * The server is `ai_service` (`app/services/tutor/group/engine.py` sends these,
 * `app/routers/tutor_class.py` serves the HTTP calls). Keep this file in step
 * with it: nothing here is decided by the client.
 *
 * How it travels
 * - The class is a LiveKit room. The device joins it watch-only (it cannot
 *   publish sound or video), so learners never see or hear each other.
 * - The teacher's seat has the identity `teacher`. Class events arrive as
 *   reliable data messages on the topic `class` (plain JSON text), or, when
 *   one is too large for a data message, as a text stream on `class.big`.
 * - ACCEPT EVENTS ONLY FROM THE IDENTITY `teacher`. Any seat in the room can
 *   technically send a data message to the others; one that does not come
 *   from the teacher must be dropped unread.
 * - A message can also arrive with NO sender at all. This happens for a moment
 *   right after the teacher's seat joins (the class starting, or another
 *   server carrying it on) while the device does not know that seat yet.
 *   Drop it like any other message that is not from the teacher: never guess
 *   that it was the teacher. Nothing is lost, because the next message shows a
 *   jump in `seq`, and the `hello` it triggers brings a `snapshot`.
 * - The device sends its own messages to the teacher only
 *   (`destinationIdentities: ['teacher']`, topic `class`, reliable).
 * - Events for everyone carry `seq`, a running number. A jump forward means
 *   one was missed: send `hello` and the teacher replies with a `snapshot`
 *   (the class as it stands). The teacher also sends one `snapshot` when she
 *   first sees the device in the room, but that one is often lost (see the
 *   rule about messages with no sender), so never wait for it: ask.
 * - The class can move to another server in the middle (a deploy). The
 *   leaving server sends `control` with `handover: true`; the teacher goes
 *   quiet for some seconds (10 to 12 when measured; up to about a minute
 *   when the leaving server died without notice); the new server's events
 *   start 100,000 higher in `seq`, which by the rule above makes the device
 *   send `hello`. Every `control` and every `snapshot` says whether that "one
 *   moment" is still on (`handover`); the new server sends `control` with
 *   `handover: false` just before the teacher speaks again. A question that
 *   was open at that moment is closed as void and asked again later.
 * - The room itself also tells the device, and it must listen: when the seat
 *   `teacher` LEAVES the room and the class has not ended, show the same "one
 *   moment" (the notice can be lost, and a server that died sent none). When
 *   the seat `teacher` JOINS the room, send `hello` (at most once a second):
 *   the `snapshot` that comes back says where the class stands and whether
 *   the "one moment" is still on.
 * - The teacher's face is a second seat, `spatius-avatar-agent`, whose sound
 *   and motion the avatar kit draws on the device. When THAT seat leaves the
 *   room and the class has not ended (a handover, or the server starting a
 *   failed face again), a new face seat joins a few seconds later, but the
 *   avatar kit does not pick a second face up on the same room connection:
 *   the voice carries on and the face stays frozen. The device must rebuild
 *   its room connection, in this order (proven in the real room, about 2.5 s):
 *   detach the avatar player; remove the audio elements; disconnect the old
 *   room; make a new `Room`; attach the SAME avatar player to it; connect
 *   with the same pass; send `hello`. This is a planned reconnect: the screen
 *   must not call it a lost connection.
 * - The pass from `join` is good until the class must be over, and ten
 *   minutes more (never less than half an hour, never more than four hours).
 *   A device that is refused when it connects again with it asks `join` for
 *   a new one; a class that is over gives none (410).
 * - Once the class is over the room is shut (about a minute and a half after
 *   `ended`): being put out of the room after `ended` is not a lost
 *   connection.
 * - After `ended` nothing un-ends the class on this device: later events and
 *   snapshots are not a class to go back into. (A class that did not take
 *   place can be given again later; coming in again is a new `join`.)
 * - Send `hello` once connected, and again every second until the first
 *   `snapshot` arrives (the first message can be lost while the room settles).
 * - An answer is resent until its `quiz_ack` arrives. The first answer the
 *   teacher receives is final; a repeat gets `duplicate`, which is success.
 * - The teacher ignores a device that sends more than 12 messages in 5
 *   seconds, for the rest of those 5 seconds, and answers `hello` at most
 *   once a second. A device that sends more than 40 in 5 seconds is not heard
 *   at all for the rest of those 5 seconds. Throttle reactions and resends.
 * - Nothing a learner types is shown to the room, or said by the teacher, as
 *   it arrives. A doubt is looked at first (`doubt_ack.state`); the teacher
 *   says a doubt back in her own words (`doubt_answer.question`), never the
 *   learner's. Signs that cannot be seen (direction marks, zero-width
 *   spaces) are taken out of what a learner sent.
 * - A class can have the AI teacher answer in writing (`written`): a question
 *   goes to her first, and when it was taught in this class her answer goes
 *   back to that learner alone. Assistants can also write to a learner. Say
 *   `reply: true` with whatever may be answered (`doubt`, `upvote`,
 *   `floor_say`): without it the teacher takes this for an app that cannot
 *   show an answer. With it a question is told of as `my_doubt`, always whole,
 *   as it stands; of two the one with the later `t` counts, by whichever way
 *   it came. An older server knows none of this and says `doubt_ack`.
 * - A learner's message that sounds like they need help goes to people only
 *   (`care`): nobody else sees it, and it is never said back. What they type
 *   under it (`doubt.about`), or soon after it, goes the same way. A screen
 *   that comes in anew has it again until they put it away (`doubt_close`).
 * - A class may have an ASSISTANT: a member of staff who runs it with the AI
 *   teacher. Only an assistant's seat may send sound or video (and, for as
 *   long as the assistant gives them a turn, ONE learner's seat its sound:
 *   `control.guest` / `snapshot.guest`), and a device
 *   plays it ONLY while the teacher's own messages name that seat as the
 *   speaker (`control.speaker` / `snapshot.speaker`). Sound or video from any
 *   other seat, or from that seat at any other time, is never played or shown:
 *   learners never see each other (at most their names, where the class shows
 *   them), and hear only the one who has a turn.
 * - In a class that asks for cameras (`ClassJoin.class.camera` is not "off";
 *   learners are told before they come in) its assistants may see the
 *   learners. While an assistant looks, `watched` names their seats, and each
 *   learner's device sends them a small photo of itself every `every_s`
 *   seconds: straight to those seats (topic `class.photo`), never to the
 *   teacher or a classmate. One learner at a time can be seen live (`look` to
 *   the learner, `looking` to the assistant): that video goes through a room of
 *   its own, for which only those two have a pass. The learner's screen says
 *   so before anything is sent. None of it is kept.
 * - Times are server times in milliseconds. `snapshot.server_ms` (and `t` on
 *   every event) give the offset to the device clock; count a question down
 *   to `closes_at_ms` on the server clock, never from the moment it arrived.
 */

import type { BoardOp } from "@/components/tutor/boardRenderer";

// ── names fixed by the server ───────────────────────────────────────────────

export const TEACHER_IDENTITY = "teacher";
export const AVATAR_IDENTITY = "spatius-avatar-agent";
export const CLASS_TOPIC = "class";
export const CLASS_BIG_TOPIC = "class.big";
/** A learner's small photo, on its way to an assistant's seat (JPEG bytes, no JSON). */
export const PHOTO_TOPIC = "class.photo";
/** `link_type` of a live session that is an AI class. */
export const AI_CLASS_LINK_TYPE = "ai_class";

export const HELLO_EVERY_MS = 1000;
export const ANSWER_RESEND_MS = 1200;
export const MAX_DOUBT_CHARS = 240;
export const MAX_ANSWER_CHARS = 240;
export const MAX_OPEN_DOUBTS_PER_LEARNER = 3;
/** What staff may write to a learner. */
export const MAX_REPLY_CHARS = 600;
/** The only reactions the teacher counts. */
export const CLASS_REACTIONS = ["👍", "👏", "❤️", "😮", "🤔", "😂"] as const;
export type ClassReaction = (typeof CLASS_REACTIONS)[number];

// ── shared shapes ───────────────────────────────────────────────────────────

export type ClassPhase = "lobby" | "teaching" | "quiz" | "reveal" | "recap" | "doubts" | "ended";

export interface ClassProgress {
  topic_index: number;
  topic_count: number;
  topic_title: string;
  /** Steps of the lesson done, out of `total`. */
  done: number;
  total: number;
  percent: number;
}

/** `open` = a typed or spoken answer; `poll` = options with no right answer. */
export type QuizKind = "mcq" | "numeric" | "open" | "poll";

/** A question as learners are told it: never the answer. */
export interface QuizRound {
  round_id: string;
  kind: QuizKind;
  prompt: string;
  /** Empty for `numeric` and `open`. */
  options: string[];
  /** 1, 2, 3… for the lesson's questions; 0 for the quick guess before a topic. */
  number: number;
  opens_at_ms: number;
  closes_at_ms: number;
  seconds: number;
  /** Time left when the message was sent. Prefer `closes_at_ms` on the server clock. */
  remaining_ms: number;
}

export interface LeaderRow {
  /** Equal points share a rank: 1, 2, 2, 4. */
  rank: number;
  /** First name only. */
  name: string;
  points: number;
  streak: number;
}

export interface DoubtItem {
  id: string;
  text: string;
  /** First name of the learner who asked. */
  by: string;
  votes: number;
  spoken: boolean;
  answered: boolean;
}

/** This learner's own standing. */
export interface ClassYou {
  points: number;
  /** Right answers in a row. */
  streak: number;
  rank: number | null;
  /** Learners ranked. */
  of: number;
  /** Marked questions this learner got right. */
  correct: number;
  /** Marked questions this learner answered (the quick guess and polls are not counted). */
  answered: number;
  /** What the list of scores calls them, where it does not have their name (a meeting that hides names). */
  name?: string;
}

export interface QuizRevealBody {
  round_id: string;
  /** `guess` = the unmarked quick guess: nothing to show but "thanks". */
  kind: QuizKind | "guess";
  answered: number;
  people: number;
  /** Per option, for `mcq` and `poll`; empty otherwise. */
  counts: number[];
  correct_index: number | null;
  correct_text: string | null;
  /** null when the round was not marked. */
  percent_correct: number | null;
  fastest: { name: string; ms: number } | null;
}

// ── teacher → everyone (each carries `t` and `seq`) ─────────────────────────

interface ForEveryone {
  /** Server time the event was sent. */
  t: number;
  seq: number;
}

export interface PhaseEvent extends ForEveryone {
  type: "phase";
  phase: ClassPhase;
  progress: ClassProgress;
  /** Only with `lobby`: when the class begins. */
  starts_at_ms?: number | null;
}

export interface BoardEvent extends ForEveryone {
  type: "board";
  /** true = wipe the board first (a new topic). */
  clear: boolean;
  /** Elements to add. Those of a concept appear with the sentence they belong to (see `SayEvent.index`). */
  ops: BoardOp[];
  topic_id: string | null;
  concept_id: string | null;
}

/** One piece of a spoken line, sent just before it is heard: the caption. */
export interface SayEvent extends ForEveryone {
  type: "say";
  text: string;
  /** Which sentence of the line this is (0-based) and how many there are. */
  index: number;
  count: number;
  /** Set when the line is a concept's explanation: reveal that concept's board elements up to `index`. */
  concept_id: string | null;
}

export interface QuizOpenEvent extends ForEveryone, QuizRound {
  type: "quiz_open";
}

export interface QuizProgressEvent extends ForEveryone {
  type: "quiz_progress";
  round_id: string;
  answered: number;
  people: number;
}

export interface QuizCloseEvent extends ForEveryone {
  type: "quiz_close";
  round_id: string;
  /** true = the class stopped mid-question: it counts for no one, no reveal follows. */
  void: boolean;
}

export interface QuizRevealEvent extends ForEveryone, QuizRevealBody {
  type: "quiz_reveal";
}

export interface LeaderboardEvent extends ForEveryone {
  type: "leaderboard";
  top: LeaderRow[];
  people: number;
  /** true = the moment to show it large (end of a topic). Otherwise just keep it up to date. */
  show?: boolean;
}

export interface DoubtsEvent extends ForEveryone {
  type: "doubts";
  /** The open doubts that were looked at and found fit for the room, most voted first (at most 8). */
  items: DoubtItem[];
}

/** The teacher is answering this doubt aloud now. */
export interface DoubtAnswerEvent extends ForEveryone {
  type: "doubt_answer";
  id: string;
  /** The question as the teacher says it back, in her own words: not what the learner typed. */
  question: string;
  by: string;
  text: string;
}

/** One learner has been asked to speak (`given`), or has finished (`done`). */
export interface FloorEvent extends ForEveryone {
  type: "floor";
  state: "given" | "done";
  name: string;
}

export interface PeopleEvent extends ForEveryone {
  type: "people";
  count: number;
}

/** Reactions of the last couple of seconds, as totals per emoji. */
export interface ReactionsEvent extends ForEveryone {
  type: "reactions";
  counts: Record<string, number>;
}

export interface ProgressEvent extends ForEveryone {
  type: "progress";
  progress: ClassProgress;
}

/** The assistant who is speaking to the room in place of the AI teacher. */
export interface ClassSpeaker {
  /** Their seat in the room: the only seat whose sound and video may be played, and only while named here. */
  identity: string;
  name: string;
  /** They chose to be seen as well as heard. */
  camera: boolean;
}

/** The learner whom the assistant gave a turn to speak aloud to the class. Voice only. */
export interface ClassGuest {
  identity: string;
  /** First name. */
  name: string;
  /** Their microphone is on: only then is their sound played. */
  on: boolean;
}

/** `say` = a suggested explanation (`SuggestionsEvent`): picked, never asked for with `call`. */
export type ClassCallKind = "step" | "topic" | "quiz" | "questions" | "rest" | "say";

/** What the person who leads the class called the AI teacher for. */
export interface ClassCall {
  /** step = explain one; topic = give it whole; quiz = a step's question; questions = the class's own; rest = go on with the lesson. */
  what: ClassCallKind;
  /** The step or topic; empty when it is about none. */
  title: string;
  /** false: she is getting ready, and whoever is speaking goes on. true: she has the room. */
  on: boolean;
}

/** The assistants who have the learners' photos on their screen now. */
export interface ClassWatched {
  /** Their seats: the only ones a photo is sent to. */
  to: string[];
  every_s: number;
  /** The first photo comes at a moment of its own within this time, so that a whole class does not send at once. */
  spread_s: number;
}

export interface WatchedEvent extends ForEveryone, Partial<ClassWatched> {
  type: "watched";
  /** Empty: nobody is looking any more. */
  to: string[];
}

export interface ControlEvent extends ForEveryone {
  type: "control";
  /** Staff paused the class. */
  paused: boolean;
  /** The bell has rung and the class waits for its assistant to start it (absent means `false`). */
  waiting?: boolean;
  /** Who is speaking to the room in place of the AI teacher; null or absent = nobody. */
  speaker?: ClassSpeaker | null;
  /** Who has a turn to speak aloud; null or absent = nobody. */
  guest?: ClassGuest | null;
  /** A person leads the class: the AI teacher is quiet until she is called (absent means `false`). */
  led?: boolean;
  /** null or absent = she is not called. */
  call?: ClassCall | null;
  /** A learner who asks is answered in writing by the AI teacher, when it was taught (absent means `false`). */
  written?: boolean;
  /** The class is being ended now. */
  ending: boolean;
  /**
   * `true`: the teacher is moving to another server. She goes quiet for some
   * seconds and carries on from the same step. Show "one moment", never
   * "paused". It lasts until a `control` or a `snapshot` says `false` (absent
   * means `false`); the new server says so just before she speaks again.
   */
  handover?: boolean;
}

export interface EndedEvent extends ForEveryone {
  type: "ended";
  podium: { rank: number; name: string; points: number }[];
  people: number;
  questions: number;
  /**
   * completed | ended_by_staff | time_limit | empty | stopped | room_down: the class was given (to its end or not).
   * nobody_came | rescheduled | no_lesson | credits | error: it did not take place; `rescheduled` = it was
   * moved to another time and is given then. cancelled: called off, before it began or in the middle.
   * A learner is told that it did not take place, never why (`credits` is the institute's matter).
   */
  reason: string;
  /** Whether any of it was taught. The reason alone does not say: a class can be called off in the middle. */
  given?: boolean;
}

// ── teacher → this device only (no `seq`) ───────────────────────────────────

/** The class as it stands. Replaces everything the device knows. */
export interface SnapshotEvent {
  type: "snapshot";
  t: number;
  server_ms: number;
  /** The number of the last event for everyone that this snapshot includes. */
  seq: number;
  phase: ClassPhase;
  progress: ClassProgress;
  starts_at_ms: number | null;
  class: { id: string; title: string; teacher_name: string; language: string };
  board: { topic_id: string | null; ops: BoardOp[] };
  /** The sentence being said now. */
  caption: string | null;
  /** The open question, with what this learner already answered. */
  round: (QuizRound & { your_choice: number | null; your_text: string | null; locked: boolean }) | null;
  /** The reveal on screen, only while `phase` is `reveal`. */
  reveal: (QuizRevealBody & { type: "quiz_reveal" }) | null;
  /** null for staff. */
  you: ClassYou | null;
  leaderboard: LeaderRow[];
  doubts: DoubtItem[];
  /**
   * This learner's own doubts that are still open (at most 3), with where each stands. It is the only
   * place a device learns about its own doubts again after a reload.
   */
  my_doubts: { id: string; text: string; state: DoubtLook }[];
  /**
   * This learner's questions with what became of each: the private messages they have not put away (at most
   * 10), then the newest 20 of the others. Absent from an older server.
   */
  my_questions?: MyQuestion[];
  /** The last messages of this learner's that were taken, by their `ref`, whatever became of them. */
  got?: string[];
  /** See `ControlEvent`. */
  written?: boolean;
  people: number;
  /** This learner's hand is up. */
  hand: boolean;
  staff: boolean;
  paused: boolean;
  /** The "one moment" of a move to another server is on (see `ControlEvent`). */
  handover: boolean;
  /** This seat runs the class with the AI teacher (start, pause, speak, ask a question, end). */
  assistant?: boolean;
  /** This person may be here without the camera the class asks for. Absent from an older server. */
  camera_ok?: boolean;
  /** Who is here, by name; empty in a class that does not show it. */
  names?: string[];
  /** Null or absent = nobody looks at the learners' photos. */
  watched?: ClassWatched | null;
  /** See `ControlEvent`. */
  waiting?: boolean;
  speaker?: ClassSpeaker | null;
  guest?: ClassGuest | null;
  led?: boolean;
  call?: ClassCall | null;
}

export interface QuizAckEvent {
  type: "quiz_ack";
  t: number;
  round_id: string | null;
  /** `ok` and `duplicate` both mean the answer is in. */
  status: "ok" | "closed" | "late" | "duplicate" | "invalid";
  /** What the teacher holds as this learner's answer. */
  choice?: number | null;
  text?: string | null;
}

/** This learner's own outcome of a question, sent with the reveal. */
export interface QuizResultEvent {
  type: "quiz_result";
  t: number;
  round_id: string;
  answered: boolean;
  /** null = not marked (a guess, a poll, an open answer nobody could mark). */
  correct: boolean | null;
  gained: number;
  /** A pointer for a learner who missed it; null otherwise. */
  hint: string | null;
  you: ClassYou | null;
}

/**
 * Where a learner's own doubt stands: `waiting` = the teacher has it and it is being looked at; `shown` = it
 * is on the room's list; `held` = it is kept for the human teacher and is not shown or answered in class.
 */
/** `answered` = the assistant answered it aloud: it is done. */
export type DoubtLook = "waiting" | "shown" | "held" | "answered";

/**
 * The teacher has this learner's doubt. Sent when it arrives (`waiting`; or `shown` when the same words were
 * on the list already, which counted as a vote) and again once it has been looked at (`shown` or `held`).
 */
export interface DoubtAckEvent {
  type: "doubt_ack";
  t: number;
  id: string;
  state: DoubtLook;
}

/**
 * Where a question stands, for an app that shows answers in writing. As `DoubtLook`, and: reading = the AI teacher
 * has it; chat = it asked for nothing (a greeting); care = a private message, for people only.
 */
export type QuestionLook = DoubtLook | "reading" | "chat" | "care";

/** One of this learner's own questions, whole. */
export interface MyQuestion {
  id: string;
  /** Empty with `care`: what they wrote is not said back. */
  text: string;
  state: QuestionLook;
  /** Also there while it is being explained once more, or waits for a person after that. */
  answer?: string | null;
  /** ai, staff = in writing, to this learner; aloud = as the teacher said it to the class. */
  by?: "ai" | "staff" | "aloud" | null;
  /** Which member of staff. */
  name?: string | null;
  /** The part of the lesson the answer is from. */
  part?: string | null;
  /** Staff put the AI teacher's answer right. */
  corrected?: boolean;
  /** This learner typed it; `false` = they voted for it, and get its answer too. */
  mine?: boolean;
  /** "Still not clear" (`doubt_again`) can be said of it. */
  more?: boolean;
  /** Only with `care`: what this learner is told, in full. */
  say?: string;
  /** Only with `care`, in a snapshot: it is from a while ago. Somebody else may be looking by now: it opens with a tap. */
  folded?: boolean;
}

export interface MyDoubtEvent extends MyQuestion {
  type: "my_doubt";
  t: number;
  /** The `ref` this device sent with it. Said back when it is taken. */
  ref?: string;
  /** The same question stood on the room's list: from here that one is theirs, in place of the one with this id. */
  was?: string;
}

/** A question was not taken. short = no question in it; held = staff took it off the list; full = no room for more. */
export interface DoubtRefusedEvent {
  type: "doubt_refused";
  t: number;
  reason: "short" | "held" | "full";
  ref?: string;
}

/** What one learner asked and what became of it, once the class is over. A private message is not in it. */
export interface AskedQuestion {
  text: string;
  answered: boolean;
  answer: string | null;
  by: MyQuestion["by"];
  name: string | null;
  part: string | null;
}

export interface HandEvent {
  type: "hand";
  t: number;
  up: boolean;
  /** Place in the queue of raised hands (1 = next), 0 when down. */
  position: number;
}

/** It is this learner's turn to speak: record, turn the speech into text, send `floor_say`. */
export interface FloorYoursEvent {
  type: "floor_yours";
  t: number;
  seconds: number;
}

/** This learner's own report, sent when the class ends. */
export interface ReportEvent extends ClassReport {
  type: "report";
  t: number;
  name: string;
}

export interface ClassReport {
  points: number;
  rank: number;
  of: number;
  /** Marked questions this learner got right. */
  correct: number;
  /** Marked questions this learner answered: never more than `questions`. */
  answered: number;
  /** Marked questions asked in the class (the quick guess and polls are not counted). */
  questions: number;
  best_streak: number;
  /** Concepts to go over again. */
  weak: { concept_id: string; title: string }[];
  present_ms: number;
  joined_ms: number | null;
  /** Absent from an older server, and in a report of the whole class. */
  asked?: AskedQuestion[];
  /** What the class knew them by, where names were hidden from it. */
  label?: string;
}

/** A doubt as the assistant sees it: also the ones waiting to be looked at and the ones held back from the room. */
export interface DeskDoubt {
  id: string;
  text: string;
  /** First name of who asked. */
  by: string;
  votes: number;
  state: DoubtLook;
  spoken: boolean;
  // Each of these only where it applies (never from an older server):
  /** A private message: it is for a person, and nobody else has seen it. */
  care?: boolean;
  /** Whoever wrote this private message is not in the class now: a reply reaches them if they come back before it is over. */
  left?: boolean;
  /** The learner says the answer in writing (`before`) is still not clear. */
  again?: boolean;
  before?: string;
  /** With `again`: this many others asked it too. They have the first answer, and get a new one only when it is for them too (`all`). */
  others?: number;
  /** The same question under other numbers, joined to this one: what was begun about those goes on here. */
  was?: string[];
  /** An answer the AI teacher wrote for the assistant to send, and the part of the lesson it is from. */
  draft?: string;
  part?: string;
  /** How many learners get what is written about it: whoever asked, and those who voted for it. Absent = nobody can. */
  to?: number;
}

/** A private message somebody has seen to: who, and what was written back (empty = nothing yet). */
export interface DeskTaken {
  id: string;
  text: string;
  by: string;
  taken_by: string;
  answer: string;
  /** Who wrote back. */
  name: string;
  /** As in `DeskDoubt`; 0 = their app cannot show a reply. */
  to: number;
  left?: boolean;
}

/** off = the AI teacher writes nothing; draft = she writes answers for the assistant to send; auto = she answers. */
export type AnswerMode = "off" | "draft" | "auto";

/** A question that was dealt with in writing. */
export interface WrittenAnswer {
  id: string;
  text: string;
  /** First name of who asked. */
  by: string;
  to: number;
  answer: string;
  who: "ai" | "staff";
  name: string | null;
  part: string | null;
  corrected: boolean;
  /** As in `DeskDoubt`. */
  others?: number;
  was?: string[];
  /** It goes out when the question to the class is over. */
  waits?: boolean;
}

/** Assistants only: learners' questions dealt with in writing. Sent when it changes. */
export interface AnswersEvent {
  type: "answers";
  t: number;
  mode: AnswerMode;
  /** This class can have written answers from the AI teacher at all. */
  able: boolean;
  /** How many there are; `items` are the newest. */
  n: number;
  /** Drafts that wait to be sent. */
  drafts: number;
  /** A person is teaching, and she has none of their words to answer from. */
  unheard: boolean;
  items: WrittenAnswer[];
  /** What asked for nothing: greetings, "yes", thanks. */
  chat: { n: number; items: { id: string; text: string; by: string }[] };
}

/** What only an assistant is sent, whenever it changes: the room as the person running it needs to see it. */
export interface DeskEvent {
  type: "desk";
  t: number;
  /** The first private messages that are open, and the first of the other questions. */
  doubts: DeskDoubt[];
  /** How many are open, private ones too. */
  doubts_open: number;
  /** How many private ones are (absent from an older server). */
  private_open?: number;
  /** Private messages somebody has seen to, the last one first (absent from an older server). */
  taken?: DeskTaken[];
  hands: { identity: string; name: string }[];
  hands_up: number;
  people: number;
  staff: number;
  /** Nobody is here to be taught, so the AI teacher waits; `start` has her go on without learners (absent from an older server). */
  no_learner?: boolean;
  /** Questions the assistant asked on the spot that have not been put yet. */
  questions_waiting: number;
  /** `can_jump`: an explanation is being given now, so it can be skipped or said again. */
  step: { can_jump: boolean };
  /** The lesson, topic by topic (absent from an older server). */
  outline?: { title: string }[];
  /** The topic being taught (an index into `outline`). */
  topic_index?: number;
  /** The topic an assistant sent the lesson to, until the AI teacher gets there. */
  going_to?: number | null;
  /** [topic, step] being taught, or the last one that was (all of these: absent from an older server). */
  at?: [number, number] | null;
  /** [topic, step] an assistant sent the lesson to. */
  going_to_step?: [number, number] | null;
  /** The class has questions or raised hands the AI teacher could be called for. */
  can_answer?: boolean;
  /** Something of the lesson is left for her to go on with. */
  more_to_teach?: boolean;
}

export interface OutlineStep {
  /** Its place in the topic, as the teacher counts: name the step by this, not by its place in this list. */
  i: number;
  title: string;
  /** It has a question to put to the class. */
  quiz: boolean;
  /** The AI teacher has given it. */
  done: boolean;
}

/** Assistants only: the lesson step by step. Sent when it changes. */
export interface OutlineEvent {
  type: "outline";
  t: number;
  topics: { title: string; steps: OutlineStep[] }[];
}

export interface RosterPerson {
  identity: string;
  name: string;
  here: boolean;
  hand: boolean;
  /** Marked questions answered so far, and how many of them were right. */
  answered: number;
  correct: number;
  points: number;
  /** Has answered the question that is open now; null when none is. */
  now: boolean | null;
  /** Their own camera is open; null = not known. Absent in a class that asks for no camera. */
  camera?: boolean | null;
  /** Has no camera, in a class that needs one, and asks to be let in. */
  asks_in?: boolean;
  /** How active they are, for somebody who is here (absent from an older server): from what they do, never a guess. */
  act?: "active" | "quiet" | "away";
  /** missed = questions left unanswered (`n` in a row); screen = the class is off their screen; face = nobody at the camera. */
  why?: string;
  n?: number;
  /** When it began (server time). */
  since?: number;
}

/** Who came to the class, by name. Sent to assistants only. */
export interface RosterEvent {
  type: "roster";
  t: number;
  /** The ones here first, then the ones who left (a very large class is cut off; the counts are not). */
  people: RosterPerson[];
  here: number;
  left: number;
}

/** To everyone, in a class that shows it: who is here, by name. */
export interface NamesEvent {
  type: "names";
  t: number;
  seq: number;
  names: string[];
}

/** This learner may be in the class without the camera it asks for. */
export interface CameraOkEvent {
  type: "camera_ok";
  t: number;
}

/** To one learner: an assistant opens their camera live (`token`: a pass for a room of the two of them), or is done. */
export interface LookEvent {
  type: "look";
  t: number;
  id: string;
  on: boolean;
  token?: string;
}

/** To an assistant: the learner's camera they asked for, or why there is none (any more). */
export interface LookingEvent {
  type: "looking";
  t: number;
  id: string | null;
  /** null = it is closed. */
  identity: string | null;
  name?: string;
  token?: string;
  /** left | camera_off | no_answer | failed | again (the line was made anew: ask once more). */
  reason?: string | null;
}

/** Something the class could be given next. It reaches the class only when the assistant picks it. */
export type Suggestion =
  | { id: string; kind: "quiz"; prompt: string; options: string[]; correct: number }
  /** The AI teacher explains this aloud, with a few lines on the board. */
  | { id: string; kind: "say"; title: string; say: string; board: string[] }
  /** A prepared step of the lesson that fits what is being taught now. */
  | { id: string; kind: "step"; title: string; topic: number; step: number };

/** Assistants only: what is suggested to them now, from what they have been saying (all of it, the newest first). */
export interface SuggestionsEvent {
  type: "suggestions";
  t: number;
  items: Suggestion[];
}

/** The teacher did not do what an assistant asked, and why. */
export interface ControlRefusedEvent {
  type: "control_refused";
  t: number;
  action: string;
  /** someone_is_speaking | not_in_class | no_question | bad_options | too_many_waiting | bad_topic | not_live | guest_* | no_text | no_reply | more */
  reason: string;
  /** Which question it was about (only with `reply_doubt`). */
  doubt_id?: string;
  /** `more`: it was for one learner, and this many have asked it by now. */
  to?: number;
}

export interface ControlDoneEvent {
  type: "control_done";
  t: number;
  action: string;
  waiting?: number;
}

export type ClassBroadcastEvent =
  | PhaseEvent
  | BoardEvent
  | SayEvent
  | QuizOpenEvent
  | QuizProgressEvent
  | QuizCloseEvent
  | QuizRevealEvent
  | LeaderboardEvent
  | DoubtsEvent
  | DoubtAnswerEvent
  | FloorEvent
  | PeopleEvent
  | ReactionsEvent
  | ProgressEvent
  | ControlEvent
  | NamesEvent
  | WatchedEvent
  | EndedEvent;

export type ClassPrivateEvent =
  | SnapshotEvent
  | QuizAckEvent
  | QuizResultEvent
  | DoubtAckEvent
  | MyDoubtEvent
  | DoubtRefusedEvent
  | HandEvent
  | FloorYoursEvent
  | ReportEvent
  | DeskEvent
  | RosterEvent
  | OutlineEvent
  | AnswersEvent
  | SuggestionsEvent
  | CameraOkEvent
  | LookEvent
  | LookingEvent
  | ControlRefusedEvent
  | ControlDoneEvent;

export type ClassEvent = ClassBroadcastEvent | ClassPrivateEvent;

// ── this device → teacher ───────────────────────────────────────────────────

export type ClassOutgoing =
  | { type: "hello" }
  /** `choice` for mcq / poll (option index); `text` for numeric / open. `spoken` = the text came from speech. */
  | { type: "answer"; round_id: string; choice?: number; text?: string; spoken?: boolean }
  /**
   * `reply` = this screen can show an answer in writing; `ref` = its own name for this question (at most 40
   * characters): sent again under the same name, it counts once; `about` = it was typed under this private
   * message of theirs, and is for the same people.
   */
  | { type: "doubt"; text: string; spoken?: boolean; reply?: true; ref?: string; about?: string }
  /** This learner puts a private message away. `answered` = a person's reply stood there. */
  | { type: "doubt_close"; doubt_id: string; answered: boolean }
  /** The answer in writing is still not clear (`MyQuestion.more`). */
  | { type: "doubt_again"; doubt_id: string }
  | { type: "upvote"; doubt_id: string; reply?: true }
  | { type: "hand"; up: boolean }
  /** What this learner said when given the floor. One per turn; 240 characters. */
  | { type: "floor_say"; text: string; reply?: true }
  /** From the learner who has a turn to speak aloud: my microphone is on; `false` = I am done, or would rather not. */
  | { type: "guest_mic"; on: boolean }
  | { type: "reaction"; emoji: ClassReaction }
  /** This learner's own camera is open or not (no picture goes with it); `ask` = let me in without one. */
  | { type: "camera"; on: boolean; ask?: boolean }
  /** The class is on this learner's screen, and somebody sits at the camera (null = this device cannot tell). */
  | { type: "here"; screen: boolean; face: boolean | null }
  /** The camera an assistant opened (`LookEvent.id`) is being sent, or cannot be. */
  | { type: "look"; id: string; on: boolean }
  /** From an assistant only; ignored from anyone else. */
  | { type: "control"; action: "pause" | "resume" | "end" | "start" | "give_back" | "skip" | "repeat" }
  | { type: "control"; action: "remove_doubt" | "answer_doubt"; doubt_id: string }
  /**
   * Write to whoever asked (600 characters): an answer, the draft, or the right one in place of the AI teacher's.
   * `all` = everybody who asked it, however many by then (after "still not clear" also the `others`); `one` = its author
   * alone, whatever somebody else has written to all of them since. Neither = the one learner this screen knows of: it
   * is refused (`more`) when others have asked it by then.
   */
  | { type: "control"; action: "reply_doubt"; doubt_id: string; text: string; all?: true; one?: true }
  /** Send these drafts as they are: the ones this person has before them. */
  | { type: "control"; action: "send_drafts"; doubt_ids: string[] }
  /** This person takes care of a learner's private message. */
  | { type: "control"; action: "care_doubt"; doubt_id: string }
  | { type: "control"; action: "answers"; mode: AnswerMode }
  /** The lesson goes on from this topic (an index into the desk's `outline`), or from this step of it. */
  | { type: "control"; action: "goto"; topic: number; step?: number }
  /** This person leads the class from here: the AI teacher stops, and only comes when called. */
  | { type: "control"; action: "lead" | "call_stop" }
  /** Call her, in a class a person leads (`topic` and `step` as in `goto`). */
  | { type: "control"; action: "call"; what: ClassCallKind; topic?: number; step?: number }
  /** What this person just said to the class, as text: only suggestions are made from it. */
  | { type: "control"; action: "heard"; text: string }
  | { type: "control"; action: "suggestion" | "drop_suggestion"; id: string }
  /** While speaking to the room: give this learner a turn to speak aloud, or end the turn that is on. */
  | { type: "control"; action: "let_speak"; identity: string }
  | { type: "control"; action: "stop_speak" }
  /** Let this learner in without the camera the class asks for. */
  | { type: "control"; action: "excuse_camera"; identity: string }
  /** This person has the learners' photos on their screen, or no longer. */
  | { type: "control"; action: "watch"; on: boolean }
  /** Open this learner's camera live, in place of the one that was open; null = close it. */
  | { type: "control"; action: "look"; identity: string | null }
  /** Speak to the room in place of the AI teacher (`camera`: be seen too). Sent again to switch the camera. */
  | { type: "control"; action: "take_floor"; camera: boolean }
  /** A question put to the room on the spot: 2 to 6 options (with or without a right one), or none for a typed answer. */
  | { type: "control"; action: "ask_now"; prompt: string; options: string[]; correct?: number; seconds?: number };

/** A question an assistant asks on the spot. */
export interface QuestionNow {
  prompt: string;
  options: string[];
  /** Index of the right option; left out for a poll. */
  correct?: number;
  seconds?: number;
}

// ── HTTP (`${AI_SERVICE_BASE_URL}/tutor-class/v1`) ──────────────────────────

/** `GET /availability` */
export interface ClassAvailability {
  enabled: boolean;
  link_type: typeof AI_CLASS_LINK_TYPE;
}

/** assistant = staff who run this class with the AI teacher; staff = staff looking in. */
export type ClassRole = "assistant" | "staff" | "learner";

export type ClassDoorState =
  /** Too early: doors open at `opens_at_ms` (10 minutes before the class). */
  | "not_open"
  /** Doors are open, nobody has come in yet. */
  | "open"
  | "live"
  | "ended"
  /** The class time passed and nobody came. */
  | "missed"
  | "cancelled"
  /** AI classes are off, or this one has no lesson. */
  | "unavailable";

/** The learners' own cameras: theirs to open, open until they shut it, or needed to come in. */
export type ClassCameraRule = "off" | "on" | "required";

/** `GET /classes/{schedule_id}/status` */
export interface ClassStatus {
  schedule_id: string;
  title: string;
  starts_at_ms: number | null;
  opens_at_ms: number | null;
  closes_at_ms: number | null;
  server_ms: number;
  reason: string | null;
  state: ClassDoorState;
  can_join: boolean;
  role: ClassRole;
  /** Known once the class has a lesson; null or absent before that. */
  teacher_name?: string | null;
  teacher_avatar_file_id?: string | null;
  /** How long the class is expected to take. */
  minutes?: number | null;
  language?: string | null;
  class_id?: string;
  end_reason?: string | null;
  /** Whether any of it has been taught. A class called off in the middle (`cancelled` and `given`) still has its report. */
  given?: boolean;
  /** The class is recorded. Absent from an older server. */
  recorded?: boolean | null;
  camera?: ClassCameraRule | null;
  /** Learners see the names of who is in the class. */
  show_names?: boolean | null;
  /** It is over, and its recording can be watched. */
  replay?: boolean;
  /** Given inside a meeting of this kind; whether a person leads it; whether nothing was prepared for it. */
  host?: "bbb" | null;
  led?: boolean | null;
  open?: boolean | null;
}

/** `POST /classes/{schedule_id}/join` */
export interface ClassJoin {
  state: ClassDoorState;
  /** `ice_servers`: a relay for a network that blocks live sound and video; not sent where there is none. */
  room: { url: string; token: string; ice_servers?: { urls: string[]; username?: string; credential?: string }[] };
  /** This device's seat in the room. Names are never in the room: they stay on the server. */
  identity: string;
  name: string;
  role: ClassRole;
  class: {
    id: string;
    title: string;
    teacher_name: string;
    teacher_avatar_file_id: string | null;
    language: string;
    starts_at_ms: number | null;
    minutes: number;
    recorded?: boolean;
    camera?: ClassCameraRule;
    show_names?: boolean;
    host?: "bbb" | null;
    led?: boolean;
    open?: boolean;
  };
  /** null = this class has no animated face: show the teacher's picture and play her voice. */
  face: { provider: "spatius"; app_id: string; avatar_id: string } | null;
  teacher_identity: typeof TEACHER_IDENTITY;
  avatar_identity: typeof AVATAR_IDENTITY;
  topic: typeof CLASS_TOPIC;
  big_topic: typeof CLASS_BIG_TOPIC;
  server_ms: number;
}

/**
 * Why a call was refused: `error.response.data.detail.reason`.
 * Join and status: 404 off | not_found, 403 not_yours, 409 not_open | no_lesson | credits,
 * 402 credits (staff), 410 closed | ended | cancelled.
 * Speech-to-text: 409 not_started (the class has not begun), 429 voice_busy (try typing now) |
 * voice_limit (this learner's voice answers for this class are used up), 410 ended.
 */
export type ClassRefusal =
  | "off"
  | "not_found"
  | "not_yours"
  | "not_open"
  | "no_lesson"
  | "credits"
  | "closed"
  | "ended"
  | "cancelled"
  | "not_started"
  | "voice_busy"
  | "voice_limit"
  /** A link to run a class that no longer works (401). */
  | "bad_ticket";

export interface ClassRefusalDetail {
  reason: ClassRefusal;
  /** A plain sentence for the learner. */
  message?: string;
  /** With `not_open`: when the doors open, and the server's clock now. */
  opens_at_ms?: number;
  server_ms?: number;
}

/**
 * `POST /classes/{schedule_id}/speech-to-text` (multipart `file`; at most 30 seconds and 2 MB). Only while the
 * class is being given; a learner has 24 recordings per class. Refusals: see `ClassRefusal`.
 */
export interface ClassTranscript {
  transcript: string;
  language: string;
}

/** A question as staff see it afterwards: the tally, never who chose what. */
export interface ClassSummaryRound {
  round_id: string;
  prompt: string;
  /** false for a quick guess or a poll. */
  graded: boolean;
  answered: number | null;
  correct: number | null;
}

/**
 * The class as it went, for the staff who ran it: `POST /assist/report` with their ticket, or
 * `GET /classes/{schedule_id}/report` signed in. Everything after `state` is absent for a class that was not given.
 */
export interface ClassSummary {
  state: "not_given" | "open" | "live" | "ended";
  started_at_ms?: number | null;
  ended_at_ms?: number | null;
  progress?: { topic_index: number; topic_count: number; topic_title: string } | null;
  /** Null for a class given before it was kept. */
  topics?: { title: string; taught: "all" | "part" | "none" }[] | null;
  /** How long a person spoke to the class in the AI teacher's place. Null when it was not kept. */
  live_ms?: number | null;
  learners?: { user_id: string; name: string; result: ClassReport | null }[];
  rounds?: ClassSummaryRound[];
  doubts?: ClassSummaryDoubt[];
  /** Learners' private messages: how many, and what they say for those who may read them (null for others). */
  private?: { n: number; items: ClassPrivateMessage[] | null };
  /** How many short messages asked for nothing. */
  chat?: number;
}

export interface ClassSummaryDoubt {
  id: string;
  text: string;
  by_name: string;
  votes: number;
  answered: boolean;
  removed?: boolean;
  held?: boolean;
  /** From here: absent from an older server. `answer` is empty for one answered aloud by a person. */
  answer?: string;
  answer_by?: MyQuestion["by"] | "";
  answer_name?: string;
  corrected?: boolean;
  /** Not 0 = the learner said that the answer was still not clear (then it is `answered` again, or a person's). */
  again?: number;
}

export interface ClassPrivateMessage {
  id: string;
  text: string;
  by_name: string;
  /** What a member of staff wrote back, and who. */
  answer: string | null;
  answer_name: string | null;
  /** Who said they are taking care of it. */
  care_by: string | null;
}

/** `GET /classes/{schedule_id}/my-report` (404 `not_found` for someone who was not in the class) */
export interface MyClassReport {
  state: "live" | "ended";
  class: ClassJoin["class"];
  ended_at_ms: number | null;
  end_reason: string | null;
  /** Whether any of it was taught. */
  given?: boolean;
  name: string;
  /** null until the class has ended, or when this learner was not in it. */
  result: ClassReport | null;
  podium: { rank: number; name: string; points: number }[];
  questions: number | null;
  /** What this learner asked (absent from an older server). */
  asked?: AskedQuestion[];
}

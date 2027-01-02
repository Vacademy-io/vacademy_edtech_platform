/**
 * An AI class as the learner's screen sees it: a pure reducer.
 *
 * No React, no timers, no network. Everything that happens (an event from the
 * teacher, a tap, the clock moving on) goes in as an action and a new
 * `ClassState` comes out; the same object comes back when nothing changed.
 * Every action carries `at`, the DEVICE time it happened (Date.now()).
 *
 * Reading it on a screen
 * - Times ending in `_ms` / `Ms` that come from the class are SERVER times.
 *   Use `questionMsLeft` / `msUntil`, never "seconds since it arrived".
 * - `<Whiteboard {...whiteboardProps(state)} />` draws the board: elements
 *   appear as their sentence is said, exactly as in the one-to-one lesson.
 * - Feed the events one at a time (one render each), as they arrive: the end of
 *   one explanation and the next board must not reach the whiteboard together,
 *   or the next diagram shows whole at once.
 * - "On show" (`reveal.onShow`, `leaderboard.onShow`) says that it is the
 *   moment for it on the big part of the screen; the data stays after that.
 */
import type { BoardOp } from "@/components/tutor/boardRenderer";

import {
  MAX_OPEN_DOUBTS_PER_LEARNER,
  type AnswersEvent,
  type ClassEvent,
  type ClassCall,
  type ClassCallKind,
  type Suggestion,
  type ClassGuest,
  type ClassPhase,
  type ClassProgress,
  type ClassReport,
  type ClassSpeaker,
  type ClassWatched,
  type ClassYou,
  type DeskEvent,
  type OutlineEvent,
  type RosterEvent,
  type DoubtAckEvent,
  type DoubtLook,
  type DoubtItem,
  type DoubtRefusedEvent,
  type LeaderRow,
  type MyClassReport,
  type MyDoubtEvent,
  type MyQuestion,
  type QuizResultEvent,
  type QuizRevealBody,
  type QuizRound,
  type SnapshotEvent,
} from "./protocol";

// ── what the screen shows ───────────────────────────────────────────────────

export interface ClassBoard {
  topicId: string | null;
  /** Changes when the board is wiped: the whiteboard starts empty. */
  key: string;
  /** What is on the board now, in order. Every element has an id. */
  ops: BoardOp[];
  /** Received, waiting for its sentence (or for its turn, see `nextAt`). */
  pending: BoardOp[];
  /** The elements in `pending` follow the teacher's sentences. */
  synced: boolean;
  /** The concept the last elements belong to. */
  conceptId: string | null;
  /** The sentence of the explanation being said (0-based); null when the board does not follow one. */
  sentence: number | null;
  /** The elements that appeared with this sentence. */
  focusIds: string[];
  /** Goes up when the explanation is over: whatever is still hidden in a diagram shows. */
  revealKey: number;
  /** Elements tied to no sentence are written one by one: device time of the next one. */
  nextAt: number | null;
}

export interface ClassCaption {
  text: string;
  /** First sentence of the line in this piece, and how many it holds. */
  index: number;
  count: number;
  conceptId: string | null;
}

/** Why an answer did not count. `invalid` can be answered again; `closed` and `late` cannot. */
export type AnswerRefusal = "closed" | "late" | "invalid";

export interface MyAnswer {
  /** none = not answered; sending = on its way; locked = the teacher has it; refused = see `refusal`. */
  status: "none" | "sending" | "locked" | "refused";
  choice: number | null;
  text: string | null;
  spoken: boolean;
  refusal: AnswerRefusal | null;
}

export interface OpenQuestion {
  round: QuizRound;
  /** The time is over (the teacher is marking); the reveal follows. */
  closed: boolean;
  answer: MyAnswer;
  /** "23 of 150 answered"; null until the first count arrives. */
  answered: number | null;
  people: number | null;
}

export interface ClassReveal {
  body: QuizRevealBody;
  /** The question as it was asked; null for someone who came in during the reveal. */
  round: QuizRound | null;
  /** What this learner answered; null when not known. */
  answer: MyAnswer | null;
  /** This learner's own result. Arrives a moment after the reveal; never for staff. */
  result: QuizResultEvent | null;
  /** It is the moment to show it. */
  onShow: boolean;
}

export interface DoubtAnswer {
  id: string;
  question: string;
  by: string;
  text: string;
}

/** One of this learner's questions, as the teacher spoke of it last. */
export interface OwnQuestion extends MyQuestion {
  /** Server time of that word: nothing older takes its place. */
  at: number;
  /** Something was written to this learner that they have not seen yet. */
  unread: boolean;
  /** They are done with it: not shown any more, unless something new is written. */
  closed?: boolean;
  /** Nothing was heard of it for long, and the teacher was asked how it stands. Once is enough. */
  chased?: boolean;
  /** This device's own name for it, when it was sent from here (see `MyDoubtEvent`). */
  ref?: string;
  /** Of a private message: device time somebody last had to do with it here. A while after that it folds. */
  seenAt?: number;
}

export interface ClassDoubts {
  /** This learner's questions, oldest first. Empty with an older server: then `outgoing` says where the last one stands. */
  own: OwnQuestion[];
  /** The room's open doubts, most voted first (at most 8). */
  items: DoubtItem[];
  /** The one being answered aloud now, with its answer. */
  answering: DoubtAnswer | null;
  /** Everything answered while this device was in the class, oldest first. */
  answered: DoubtAnswer[];
  /** Ids of this learner's own doubts (nobody votes for their own). */
  mine: string[];
  /** Ids this learner voted for. */
  voted: string[];
  /** The words this learner sent, by the id the teacher gave them. */
  asked: Record<string, string>;
  /** The doubt this learner sent last. */
  outgoing: OutgoingDoubt | null;
  /** What they sent last under a private message of theirs: how it stands is said there, and nowhere else. */
  aside: OutgoingDoubt | null;
  /** What is typed under a private message goes to the same people. (An older server knows of none: it would put it on the class's list.) */
  privately: boolean;
  /** Until this device time what is private does not fold under their hands: they are writing there. */
  keptUntil: number | null;
}

export interface OutgoingDoubt {
  text: string;
  spoken: boolean;
  /** Device time it left this device; null while it has not, or when somebody else gives the class since: then it goes (again) by itself. */
  leftAt: number | null;
  /** Known once the teacher has it. */
  id: string | null;
  /** This device's own name for it, which the teacher says back (see `MyDoubtEvent`). The same each time it is sent. */
  ref?: string;
  /** Only of `ClassDoubts.aside`: the private message it was typed under. */
  about?: string;
  /**
   * waiting = the teacher has it, and the room sees it once it has been looked at;
   * sent = it is on the room's list; held = it is kept for the human teacher and
   * not taken in the class; not_taken = no answer from the teacher (three are open
   * already, or it is not a question): offer to try again; refused = she said why.
   * Once the teacher speaks of it as one of `ClassDoubts.own`, it is only there. (One written under a
   * private message is "sent" then, until the next one.)
   */
  status: "sending" | "waiting" | "sent" | "held" | "not_taken" | "refused";
  why?: DoubtRefusedEvent["reason"];
  /** That it did not arrive has been on their screen. */
  seen?: boolean;
  /** Of `aside`: they put their private messages away since. That it arrives does not bring them back. */
  closed?: boolean;
}

export interface MyTurn {
  seconds: number;
  /** Server time the turn ends. */
  endsAtMs: number;
  /** The question was sent. */
  said: boolean;
}

export interface ClassFloor {
  /** First name of the learner who has the floor. */
  name: string | null;
  /** Set when it is this learner. */
  mine: MyTurn | null;
}

export interface ClassHand {
  up: boolean;
  /** Place in the queue, 1 = next. 0 when down; null when up but not known (after reconnecting). */
  position: number | null;
  /** What was asked for and not confirmed yet. */
  asking: boolean | null;
}

export interface ReactionBurst {
  /** For a React key. */
  id: number;
  /** Device time it arrived. */
  at: number;
  counts: Record<string, number>;
}

export interface ClassEnding {
  podium: { rank: number; name: string; points: number }[];
  /** null when only the report could be fetched. */
  people: number | null;
  questions: number | null;
  reason: string | null;
  /** Whether any of the class was taught, as the server says. null when it did not say. */
  given: boolean | null;
}

export interface ClassState {
  phase: ClassPhase;
  /** The class as it stands has been received at least once. Until then show "joining". */
  snapshotSeen: boolean;
  /** Something was missed: ask the teacher for a `snapshot`. */
  snapshotNeeded: boolean;
  /** Number of the last event for everyone; null right after a new connection. */
  lastSeq: number | null;
  progress: ClassProgress | null;
  /** Server time of the bell. */
  startsAtMs: number | null;
  info: SnapshotEvent["class"] | null;
  staff: boolean;
  board: ClassBoard;
  caption: ClassCaption | null;
  question: OpenQuestion | null;
  reveal: ClassReveal | null;
  /** A question was taken back ("that question did not count"). Goes away by itself. */
  voided: { roundId: string; at: number } | null;
  /** This learner's standing; null for staff. */
  you: ClassYou | null;
  leaderboard: { top: LeaderRow[]; onShow: boolean };
  doubts: ClassDoubts;
  floor: ClassFloor;
  hand: ClassHand;
  people: number;
  /** Who is here, by name; empty in a class that does not show it. */
  names: string[];
  /** This person may be here without the camera the class asks for. */
  cameraOk: boolean;
  /** The assistants who have the learners' photos on their screen now; null = nobody. */
  watched: ClassWatched | null;
  /** The last few seconds of the room's reactions. */
  reactions: ReactionBurst[];
  /** Staff paused the class. */
  paused: boolean;
  /** This seat runs the class with the AI teacher. */
  assistant: boolean;
  /** The bell has rung and the class waits for its assistant to start it. */
  waiting: boolean;
  /** The assistant speaking to the room in place of the AI teacher. Only this seat's sound and video may be played. */
  speaker: ClassSpeaker | null;
  /** The learner who has a turn to speak aloud. The only learner's seat whose sound may be played, and only while `on`. */
  guest: ClassGuest | null;
  /** Assistants only: the room as the person running it needs to see it. */
  desk: DeskEvent | null;
  /** Assistants only: who came. Null until it arrives (or for good, from an older server). */
  roster: RosterEvent | null;
  /** Assistants only: the lesson step by step. Null until it arrives (or for good, from an older server). */
  outline: OutlineEvent | null;
  /** Assistants only: what is suggested to them now. */
  suggestions: Suggestion[];
  /** Assistants only: questions dealt with in writing. Null until it arrives (or for good, from an older server). */
  answers: AnswersEvent | null;
  /** The AI teacher answers learners in writing, when it was taught. */
  written: boolean;
  /** A person leads the class: the AI teacher is quiet until she is called. */
  led: boolean;
  /** What she was called for; null when she is not. */
  call: ClassCall | null;
  /** Assistants only: the last thing the teacher said about what they asked for. Goes away by itself. */
  controlNote: { action: string; reason: string | null; doubtId?: string; to?: number; at: number } | null;
  /** The class is moving to another server: "one moment", never "paused". */
  oneMoment: boolean;
  /** Device time "one moment" began. */
  oneMomentSince: number | null;
  /** The class is being ended now. */
  ending: boolean;
  /** Set once the class is over. */
  ended: ClassEnding | null;
  /** This learner's own report, once the class is over. */
  report: ClassReport | null;
  /** Server clock minus device clock, in ms, and the samples it comes from. */
  clockOffset: number;
  clockSamples: number[];
}

// ── what can happen ─────────────────────────────────────────────────────────

export type ClassAction =
  /** A message from the teacher. */
  | { type: "event"; event: ClassEvent; at: number }
  /** This learner answered the open question (a choice, or a text). */
  | { type: "answer"; roundId: string; choice?: number; text?: string; spoken?: boolean; at: number }
  | { type: "doubt"; text: string; spoken?: boolean; ref?: string; about?: string; at: number }
  /** It left this device. */
  | { type: "doubt_left"; ref: string; at: number }
  /** It did not arrive, and they want it to go once more: as it is, and under the same name. */
  | { type: "doubt_retry"; ref: string; at: number }
  /** What was written to this learner has been on their screen. (`id` = the `ref` of one that did not arrive: that they were told so.) */
  | { type: "answer_read"; id: string; at: number }
  /** They are done with it: off their screen. */
  | { type: "answer_closed"; id: string; at: number }
  /** They want to read what was told them in private a while ago. */
  | { type: "private_opened"; at: number }
  /** They are writing under it: it does not fold under their hands. `empty` = what they wrote is all gone again. */
  | { type: "private_kept"; empty: boolean; at: number }
  /** They said that it is still not clear. */
  | { type: "doubt_again"; id: string; at: number }
  | { type: "upvote"; doubtId: string; at: number }
  | { type: "hand"; up: boolean; at: number }
  /** This learner said their question on the floor. */
  | { type: "floor_said"; at: number }
  /** This learner ended their own turn to speak aloud. */
  | { type: "turn_done"; at: number }
  /** A connection to the room was made (again): what was sent meanwhile is unknown. */
  | { type: "connected"; at: number }
  /** The teacher's seat left the room: "one moment", whether or not a notice came. */
  | { type: "teacher_left"; at: number }
  | { type: "teacher_joined"; at: number }
  /** The server's clock, read from an HTTP answer. */
  | { type: "clock"; serverMs: number; at: number }
  /** The server says the class is over (no `ended` event was received). */
  | { type: "over"; reason: string | null; given?: boolean | null; at: number }
  /** The report as fetched over HTTP. */
  | { type: "report"; report: MyClassReport; at: number }
  /** Time passing; about four times a second is plenty. */
  /** `away` = the line is down: what is waited for is not late. */
  | { type: "tick"; at: number; away?: boolean };

/** Elements tied to no sentence appear this far apart, as in the one-to-one lesson. */
export const WRITE_EVERY_MS = 900;
const REACTION_MS = 4000;
const CONTROL_NOTE_MS = 6000;
const VOIDED_MS = 6000;
/** No word from the teacher about a doubt this long after it left: it was not taken. */
const DOUBT_WAIT_MS = 6000;
/**
 * What is private folds this long after they last had to do with it: somebody else may be looking by then. Later
 * where a person wrote back, or where they are writing. (In a snapshot the teacher has folded it after the same time.)
 */
const PRIVATE_OPEN_MS = 60_000;
const PRIVATE_LONGER_MS = 600_000;
/** That they are writing is noted this often. */
const TYPED_EVERY_MS = 5_000;
/** One the teacher is still to look at after this long: she is asked how it stands (her word may have been lost). */
const CHASE_AFTER_MS = 20_000;
/** A snapshot holds this many of a learner's questions, and of their private messages: with fewer in it, it holds them all. */
const SNAPSHOT_QUESTIONS = 20;
const SNAPSHOT_PRIVATE = 10;
/** A turn to speak whose end was missed is over this long after its time. */
const TURN_GRACE_MS = 4000;
const CLOCK_SAMPLES = 20;

const NO_OPS: BoardOp[] = [];
const NO_IDS: string[] = [];
const NO_ANSWER: MyAnswer = { status: "none", choice: null, text: null, spoken: false, refusal: null };
const NO_FLOOR: ClassFloor = { name: null, mine: null };
const HAND_DOWN: ClassHand = { up: false, position: 0, asking: null };

export function initialClassState(): ClassState {
  return {
    phase: "lobby",
    snapshotSeen: false,
    snapshotNeeded: true,
    lastSeq: null,
    progress: null,
    startsAtMs: null,
    info: null,
    staff: false,
    board: {
      topicId: null, key: "b0", ops: NO_OPS, pending: NO_OPS, synced: false, conceptId: null, sentence: null,
      focusIds: NO_IDS, revealKey: 0, nextAt: null,
    },
    caption: null,
    question: null,
    reveal: null,
    voided: null,
    you: null,
    leaderboard: { top: [], onShow: false },
    doubts: {
      own: [], items: [], answering: null, answered: [], mine: [], voted: [], asked: {}, outgoing: null, aside: null, privately: false, keptUntil: null,
    },
    floor: NO_FLOOR,
    hand: HAND_DOWN,
    people: 0,
    names: [],
    cameraOk: false,
    watched: null,
    reactions: [],
    paused: false,
    assistant: false,
    waiting: false,
    speaker: null,
    guest: null,
    desk: null,
    roster: null,
    outline: null,
    suggestions: [],
    answers: null,
    written: false,
    led: false,
    call: null,
    controlNote: null,
    oneMoment: false,
    oneMomentSince: null,
    ending: false,
    ended: null,
    report: null,
    clockOffset: 0,
    clockSamples: [],
  };
}

// ── clock ───────────────────────────────────────────────────────────────────

/**
 * A message is never early, only late: each one gives "server time it was sent
 * minus device time it arrived", which is at most the true offset. The largest
 * of the recent ones is the closest to it.
 */
function withClock(state: ClassState, serverMs: unknown, at: number): ClassState {
  if (typeof serverMs !== "number" || !Number.isFinite(serverMs)) return state;
  const clockSamples = [...state.clockSamples, serverMs - at].slice(-CLOCK_SAMPLES);
  return { ...state, clockSamples, clockOffset: Math.max(...clockSamples) };
}

/** The server's clock at this moment. */
export const serverNow = (state: Pick<ClassState, "clockOffset">, deviceNow: number): number =>
  deviceNow + state.clockOffset;

/** Milliseconds until a server time, never below 0. */
export const msUntil = (state: Pick<ClassState, "clockOffset">, serverMs: number, deviceNow: number): number =>
  Math.max(0, serverMs - serverNow(state, deviceNow));

/** Milliseconds left to answer the open question; 0 when there is none or its time is over. */
export function questionMsLeft(state: Pick<ClassState, "clockOffset" | "question">, deviceNow: number): number {
  const q = state.question;
  return !q || q.closed ? 0 : msUntil(state, q.round.closes_at_ms, deviceNow);
}

/**
 * This learner can answer the open question now. Also while staff have paused
 * the class: a pause takes hold after the step under way, so the clock of an
 * open question runs on and its answers count.
 */
export function canAnswer(state: ClassState, deviceNow: number): boolean {
  const q = state.question;
  if (!q || state.staff || state.oneMoment || questionMsLeft(state, deviceNow) <= 0) return false;
  return q.answer.status === "none" || (q.answer.status === "refused" && q.answer.refusal === "invalid");
}

/** How many more doubts this learner can have open (as far as this device knows). */
export function doubtsLeft({ doubts, written }: Pick<ClassState, "doubts" | "written">): number {
  if (written) return MAX_OPEN_DOUBTS_PER_LEARNER; // she takes each as it comes
  const answered = new Set(doubts.answered.map((d) => d.id));
  const open = doubts.own.length
    ? doubts.own.filter((q) => q.mine && (q.state === "waiting" || q.state === "shown"))
    : doubts.mine.filter((id) => !answered.has(id));
  return Math.max(0, MAX_OPEN_DOUBTS_PER_LEARNER - open.length);
}

// ── board ───────────────────────────────────────────────────────────────────

/** The props of `components/tutor/Whiteboard`. `teacherName` is the screen's to add. */
export function whiteboardProps(state: Pick<ClassState, "board">) {
  const { ops, key, revealKey, sentence, focusIds } = state.board;
  return { ops, liveOps: NO_OPS, boardKey: key, revealKey, sentence, focusIds };
}

const opId = (op: BoardOp): string => (typeof op.id === "string" ? op.id : "");
const sayIndex = (op: BoardOp): number => (typeof op.say_index === "number" ? op.say_index : 0);

/** The whiteboard draws an element without an id again and again: number those by their place on the board. */
const withIds = (ops: BoardOp[], from: number): BoardOp[] =>
  ops.map((op, i) => (opId(op) ? op : { ...op, id: `el-${from + i}` }));

const nextKey = (key: string): string => `b${Number(key.slice(1)) + 1}`;

/** Everything not written yet lands now: the explanation is over. */
function settle(board: ClassBoard): ClassBoard {
  if (!board.synced && !board.pending.length) return board;
  return {
    ...board,
    ops: board.pending.length ? [...board.ops, ...board.pending] : board.ops,
    pending: NO_OPS,
    synced: false,
    focusIds: NO_IDS,
    revealKey: board.revealKey + 1,
    nextAt: null,
  };
}

/** The elements of every sentence up to this one are on the board. */
function writeUpTo(board: ClassBoard, sentence: number): ClassBoard {
  const now = board.pending.filter((op) => sayIndex(op) <= sentence);
  return {
    ...board,
    ops: now.length ? [...board.ops, ...now] : board.ops,
    pending: now.length ? board.pending.filter((op) => sayIndex(op) > sentence) : board.pending,
    focusIds: now.length ? now.map(opId) : NO_IDS,
    sentence,
  };
}

function addToBoard(
  board: ClassBoard,
  add: { clear: boolean; ops: BoardOp[]; topicId: string | null; conceptId: string | null },
  at: number,
): ClassBoard {
  let b: ClassBoard = add.clear
    ? {
        ...board, key: nextKey(board.key), ops: NO_OPS, pending: NO_OPS, synced: false, sentence: null, focusIds: NO_IDS,
        nextAt: null,
      }
    : settle(board);
  b = { ...b, topicId: add.topicId, conceptId: add.conceptId };
  if (!add.ops.length) return b;
  const ops = withIds(add.ops, b.ops.length);
  // The elements of an explanation carry the sentence they belong to; the first
  // ones land with the board, the rest as the teacher gets there.
  if (add.conceptId !== null && ops.some((op) => typeof op.say_index === "number")) {
    return writeUpTo({ ...b, pending: ops, synced: true, nextAt: null }, 0);
  }
  return {
    ...b,
    ops: [...b.ops, ops[0] as BoardOp],
    pending: ops.slice(1),
    synced: false,
    sentence: null,
    focusIds: NO_IDS,
    nextAt: ops.length > 1 ? at + WRITE_EVERY_MS : null,
  };
}

function boardFromSnapshot(board: ClassBoard, snap: SnapshotEvent["board"]): ClassBoard {
  const ops = withIds(snap.ops, 0);
  const known = [...board.ops, ...board.pending];
  const sameStart = snap.topic_id === board.topicId && known.every((op, i) => i < ops.length && opId(ops[i] as BoardOp) === opId(op));
  // Nothing missed: how far the writing has got is this device's own business.
  if (sameStart && known.length === ops.length) return board;
  // Something was added: it joins what is there, without starting over.
  const keep = sameStart && known.length > 0;
  return {
    topicId: snap.topic_id, key: keep ? board.key : nextKey(board.key), ops, pending: NO_OPS, synced: false,
    conceptId: null, sentence: null, focusIds: NO_IDS, revealKey: board.revealKey + 1, nextAt: null,
  };
}

// ── snapshot ────────────────────────────────────────────────────────────────

function fromSnapshot(state: ClassState, snap: SnapshotEvent, at: number): ClassState {
  const over = snap.phase === "ended";
  // Numbers going backwards: a snapshot that travelled slower than newer events (a large one goes by a
  // slower way). It would take back what they said, a question just opened for one: ask for a fresh one.
  const stale = state.lastSeq !== null && snap.seq < state.lastSeq;
  if (stale && state.snapshotSeen) return state.snapshotNeeded ? state : { ...state, snapshotNeeded: true };
  const doubtsOn = snap.phase === "doubts" && !snap.handover;
  const doubts = doubtsFromSnapshot(state.doubts, snap, doubtsOn, !state.snapshotSeen, at);
  return {
    ...state,
    snapshotSeen: true,
    snapshotNeeded: stale,
    lastSeq: snap.seq,
    phase: snap.phase,
    progress: snap.progress,
    startsAtMs: snap.starts_at_ms,
    info: snap.class,
    staff: snap.staff,
    board: boardFromSnapshot(state.board, snap.board),
    caption: captionFromSnapshot(state.caption, snap.caption),
    question: questionFromSnapshot(state.question, snap),
    reveal: revealFromSnapshot(state, snap),
    you: snap.you,
    leaderboard: { top: snap.leaderboard, onShow: state.leaderboard.onShow && snap.phase === state.phase && !over },
    doubts: over ? doubtsOver(doubts, state.phase) : doubts,
    // The snapshot does not say who has the floor: a turn goes on until its time is over.
    floor: doubtsOn ? state.floor : NO_FLOOR,
    hand: snap.hand
      ? { up: true, position: state.hand.up ? state.hand.position : null, asking: null }
      : HAND_DOWN,
    people: snap.people,
    names: snap.names ?? [],
    cameraOk: snap.camera_ok === true,
    watched: over ? null : readWatched(snap.watched),
    paused: snap.paused,
    assistant: snap.assistant === true,
    waiting: snap.waiting === true && !over,
    speaker: over ? null : sameSpeaker(state.speaker, readSpeaker(snap.speaker)),
    guest: over ? null : sameGuest(state.guest, readGuest(snap.guest)),
    led: snap.led === true,
    written: snap.written === true && !over,
    call: over ? null : sameCall(state.call, readCall(snap.call)),
    oneMoment: snap.handover === true && !over,
    oneMomentSince: snap.handover === true && !over ? (state.oneMomentSince ?? at) : null,
    ending: over ? false : state.ending,
  };
}

const lookStatus = (look: DoubtLook | undefined): OutgoingDoubt["status"] =>
  look === "waiting" ? "waiting" : look === "held" ? "held" : "sent";

/** In the order they were asked: the teacher numbers them. */
const inOrder = (questions: OwnQuestion[]): OwnQuestion[] =>
  [...questions].sort((a, b) => (Number(a.id.slice(1)) || 0) - (Number(b.id.slice(1)) || 0));

/** The teacher is still to look at it. */
const unlooked = (q: MyQuestion): boolean => q.state === "reading" || q.state === "waiting";

/** What was written to this learner about it: by the AI teacher, by staff, or what a private message is told. */
const saidToThem = (q: MyQuestion): string => (q.state === "care" || q.by === "ai" || q.by === "staff" ? (q.answer ?? q.say ?? "") : "");

/** A question as the teacher speaks of it now, after what was known of it. */
function ownQuestion(now: MyQuestion, before: OwnQuestion | undefined, t: number, ref = before?.ref): OwnQuestion {
  const { id, text, state, answer, by, name, part, corrected, mine, more, say } = now;
  const said = saidToThem(now);
  const news = said !== "" && (!before || said !== saidToThem(before));
  // Open here, it folds by itself: the teacher cannot know when it was looked for.
  const folded = before && !news ? before.folded === true : now.folded === true;
  return {
    id, text, state, answer, by, name, part, corrected, mine, more, say, folded, ref, seenAt: before?.seenAt,
    // Of an old private message only what a person wrote back is news.
    at: t, unread: said !== "" && (news || before?.unread === true) && !(folded && by !== "staff"),
    closed: !news && before?.closed === true, chased: unlooked(now) && before?.chased === true,
  };
}

const called = (sent: OutgoingDoubt | null, refs: string[]): boolean => sent?.ref !== undefined && refs.includes(sent.ref);

/** The teacher has the ones that this device calls `refs`. */
const tookDoubts = ({ outgoing, aside }: ClassDoubts, refs: string[]): Pick<ClassDoubts, "outgoing" | "aside"> => ({
  outgoing: called(outgoing, refs) ? null : outgoing,
  aside: aside && called(aside, refs) ? { ...aside, text: "", status: "sent" } : aside,
});

/**
 * What they wrote under a private message has arrived, and no more than that: it stands where they wrote it, or
 * nowhere when they have put that away.
 */
const receipt = (q: OwnQuestion, aside: OutgoingDoubt | null, at: number): OwnQuestion =>
  q.state !== "care" || q.answer ? q : { ...q, unread: false, seenAt: at, closed: aside?.closed === true };

/**
 * Whoever hears this device from here on may not have had what was sent last (another server gives the class,
 * or the line was away): it goes once more. Under the same name: should they have it, it stays one.
 */
function sentAnew(state: ClassState): ClassState {
  const { outgoing, aside, privately } = state.doubts;
  const anew = (sent: OutgoingDoubt | null) =>
    sent?.ref !== undefined && (sent.status === "not_taken" || (sent.status === "sending" && sent.leftAt !== null))
      ? { ...sent, status: "sending" as const, leftAt: null, seen: false }
      : sent;
  const next = { outgoing: anew(outgoing), aside: privately ? anew(aside) : aside };
  return next.outgoing === outgoing && next.aside === aside ? state : { ...state, doubts: { ...state.doubts, ...next } };
}

/** The ids that are this learner's own, or that they voted for by asking the same. */
const mineOf = (own: OwnQuestion[], voted: string[]): string[] => own.filter((q) => q.mine && !voted.includes(q.id)).map((q) => q.id);

/**
 * This learner's questions as a snapshot has them. One it does not know is no longer theirs: it stood on the
 * list under another number, or was put away on another screen, or was lost with a server that broke down; then
 * it is asked again. (Unless this device heard of it since, or there were too many for the snapshot.)
 */
function ownFromSnapshot(
  mine: ClassDoubts, theirs: MyQuestion[], snap: SnapshotEvent, first: boolean, at: number,
): Pick<ClassDoubts, "own" | "mine" | "outgoing" | "aside"> {
  const known = new Map(mine.own.map((q) => [q.id, q]));
  const listed = new Set(theirs.map((q) => q.id));
  const unknown = mine.own.filter((q) => !listed.has(q.id));
  const ordinary = theirs.filter((q) => q.state !== "care");
  const full = { care: theirs.length - ordinary.length >= SNAPSHOT_PRIVATE, other: ordinary.length >= SNAPSHOT_QUESTIONS };
  const kept = unknown.filter((q) => q.at > snap.t || full[q.state === "care" ? "care" : "other"]);
  const last = ordinary.at(-1)?.id;
  // What arrived she names. (Where she names nothing at all, it is known by its words.)
  const { got = [] } = snap;
  const took = tookDoubts(mine, got);
  const arrived = mine.aside?.status !== "sent" && took.aside?.status === "sent";
  const own = inOrder([...kept, ...theirs.map((q) => {
    const before = known.get(q.id);
    if (before && before.at > snap.t) return before;
    const now = ownQuestion(q, before, snap.t);
    if (arrived && !before) return receipt(now, took.aside, at);
    // Someone who has just come in (again) has read most of it: at most the newest is news to them. (What is
    // said to them in private counts until they put it away: a person may have written while they were gone.)
    return first && now.unread && q.state !== "care" && q.id !== last ? { ...now, unread: false } : now;
  })]);
  const there = ({ ref, text }: { ref?: string; text: string }) =>
    (ref !== undefined && got.includes(ref)) || ((ref === undefined || !snap.got) && own.some((q) => sameWords(q.text, text)));
  const lost = unknown.filter((q) => !kept.includes(q) && q.mine !== false && !DONE.has(q.state) && !there(q)).at(-1);
  let { outgoing } = took;
  // One with a number is from an older server, which had it: from here on the question itself says how it stands.
  if (outgoing && (outgoing.id !== null || there(outgoing))) outgoing = null;
  if (!outgoing && lost) outgoing = { text: lost.text, spoken: false, leftAt: null, id: null, ref: lost.ref ?? `again-${lost.id}`, status: "sending" };
  return { own, mine: mineOf(own, mine.voted), outgoing, aside: took.aside };
}

/** Nothing is lost with one of these when a server knows it no more. */
const DONE: ReadonlySet<string> = new Set(["chat", "answered", "care"]);

/**
 * The room's list, and this learner's own open doubts as the teacher holds them. What this learner voted
 * for or typed only this device knows; which doubts are its own it learns again here after a reload.
 */
function doubtsFromSnapshot(mine: ClassDoubts, snap: SnapshotEvent, doubtsOn: boolean, first: boolean, at: number): ClassDoubts {
  const privately = Array.isArray(snap.my_questions);
  // Without a box to write in privately, what is private folds as when it is only read.
  const base = { ...mine, items: snap.doubts, answering: doubtsOn ? mine.answering : null, privately, keptUntil: privately ? mine.keptUntil : null };
  if (Array.isArray(snap.my_questions)) return { ...base, ...ownFromSnapshot(mine, snap.my_questions, snap, first, at) };
  // It must not go to whoever would show it to the class.
  if (mine.aside?.status === "sending") base.aside = { ...mine.aside, status: "not_taken" };
  // Absent in a recording made before the teacher sent it: then what this device knows stands.
  const own = (snap as Partial<SnapshotEvent>).my_doubts;
  if (!own) return base;
  const listed = new Set([...own.map((d) => d.id), ...snap.doubts.map((d) => d.id)]);
  let outgoing = mine.outgoing;
  if (outgoing) {
    // The doubt sent last: what the teacher holds says where it stands (its own word may have been lost).
    const sent = outgoing;
    const held = own.find((d) => (sent.id !== null ? d.id === sent.id : sameWords(d.text, sent.text)));
    if (held) outgoing = { ...sent, id: held.id, status: lookStatus(held.state) };
  } else {
    // A device that has just come in again: say where the newest one stands.
    const last = own.at(-1);
    if (last) outgoing = { text: last.text, spoken: false, leftAt: at, id: last.id, status: lookStatus(last.state) };
  }
  // One answered or taken off while this device was away is no longer one of the learner's open doubts.
  // The one just sent stays whatever this snapshot says: it may have been made before the doubt arrived.
  const kept = mine.mine.filter((id) => listed.has(id) || id === outgoing?.id);
  const asked = { ...mine.asked };
  for (const d of own) asked[d.id] ??= d.text;
  return { ...base, mine: [...kept, ...own.map((d) => d.id).filter((id) => !kept.includes(id))], asked, outgoing };
}

function captionFromSnapshot(mine: ClassCaption | null, text: string | null): ClassCaption | null {
  if (text === null) return null;
  return mine?.text === text ? mine : { text, index: 0, count: 1, conceptId: null };
}

function questionFromSnapshot(mine: OpenQuestion | null, snap: SnapshotEvent): OpenQuestion | null {
  if (!snap.round) {
    // The time is over and the teacher is marking: the question stays until its reveal.
    return mine && snap.phase === "quiz" && !snap.handover ? { ...mine, closed: true } : null;
  }
  const { your_choice, your_text, locked, ...round } = snap.round;
  // A question taken back is asked again under the same id: only the same opening is the same question.
  const same = mine && mine.round.round_id === round.round_id && mine.round.opens_at_ms === round.opens_at_ms ? mine : null;
  const answer: MyAnswer = locked
    ? { status: "locked", choice: your_choice, text: your_text, spoken: same?.answer.spoken ?? false, refusal: null }
    : same && same.answer.status !== "locked"
      ? same.answer
      : NO_ANSWER;
  return { round, closed: false, answer, answered: same?.answered ?? null, people: same?.people ?? null };
}

/** A copy of a message without its envelope fields. */
function without<T extends object, K extends keyof T>(from: T, ...keys: K[]): Omit<T, K> {
  const copy = { ...from };
  for (const key of keys) delete copy[key];
  return copy;
}

function revealFromSnapshot(state: ClassState, snap: SnapshotEvent): ClassReveal | null {
  if (!snap.reveal) return state.reveal ? { ...state.reveal, onShow: false } : null;
  const body = without(snap.reveal, "type");
  const mine = state.reveal?.body.round_id === body.round_id ? state.reveal : null;
  const asked = state.question?.round.round_id === body.round_id ? state.question : null;
  return {
    body,
    round: mine?.round ?? asked?.round ?? null,
    answer: mine?.answer ?? asked?.answer ?? null,
    result: mine?.result ?? null,
    onShow: true,
  };
}

// ── events ──────────────────────────────────────────────────────────────────

/**
 * What is still taken once the class is over: the ending itself (it follows the last `phase`), this learner's
 * report, the teacher's goodbye, which she says after the ending, and what became of a question: what a learner
 * in trouble is told must reach them, however late they wrote.
 */
const AFTER_THE_END: ReadonlySet<string> = new Set(["ended", "report", "say", "my_doubt"]);

function applyEvent(state: ClassState, event: ClassEvent, at: number): ClassState {
  // After the end nothing un-ends the class on this device: a class given again later is a new visit.
  if (state.phase === "ended" && !AFTER_THE_END.has(event.type)) return state;
  if (event.type === "snapshot") return fromSnapshot(withClock(state, event.server_ms, at), event, at);
  const seq = "seq" in event ? event.seq : null;
  if (seq === null) return applyOne(withClock(state, event.t, at), event, at);
  if (state.lastSeq !== null && seq <= state.lastSeq) return state; // a repeat
  const missed = state.lastSeq !== null && seq > state.lastSeq + 1;
  const next = applyOne(withClock(state, event.t, at), event, at);
  return { ...next, lastSeq: seq, snapshotNeeded: next.snapshotNeeded || missed };
}

/** The big part of the screen moves on: a reveal or a leaderboard on show steps back. */
function clearStage(state: ClassState): ClassState {
  return {
    ...state,
    reveal: state.reveal?.onShow ? { ...state.reveal, onShow: false } : state.reveal,
    leaderboard: state.leaderboard.onShow ? { ...state.leaderboard, onShow: false } : state.leaderboard,
  };
}

function applyOne(state: ClassState, event: Exclude<ClassEvent, SnapshotEvent>, at: number): ClassState {
  switch (event.type) {
    case "phase": {
      // The thanks for a quick guess has no phase of its own: it stays until the board moves on.
      const guess = event.phase === "teaching" && state.reveal?.onShow && state.reveal.body.kind === "guess";
      const cleared = event.phase === "reveal" || guess ? state : clearStage(state);
      const quizzing = event.phase === "quiz" || event.phase === "reveal";
      const doubts = event.phase === "doubts";
      return {
        ...cleared,
        leaderboard: cleared.leaderboard.onShow ? { ...cleared.leaderboard, onShow: false } : cleared.leaderboard,
        phase: event.phase,
        progress: event.progress,
        startsAtMs: event.starts_at_ms ?? state.startsAtMs,
        board: settle(state.board),
        question: quizzing ? state.question : null,
        floor: doubts ? state.floor : NO_FLOOR,
        doubts:
          event.phase === "ended" ? doubtsOver(state.doubts, state.phase)
          : doubts || !state.doubts.answering ? state.doubts
          : { ...state.doubts, answering: null },
      };
    }
    case "progress":
      return { ...state, progress: event.progress, board: settle(state.board) };
    case "board":
      return {
        ...clearStage(state),
        board: addToBoard(
          state.board, { clear: event.clear, ops: event.ops, topicId: event.topic_id, conceptId: event.concept_id }, at,
        ),
      };
    case "say": {
      const b = state.board;
      let board = b;
      if (b.synced) {
        board = event.concept_id !== null && event.concept_id === b.conceptId
          ? writeUpTo(b, event.index + Math.max(1, event.count) - 1)
          : settle(b); // another line: the explanation is over
      }
      // The next explanation may have nothing to write: the thanks for the quick guess goes with its first words.
      const guess = event.concept_id !== null && state.reveal?.onShow && state.reveal.body.kind === "guess";
      return {
        ...(guess ? clearStage(state) : state),
        board,
        caption: { text: event.text, index: event.index, count: event.count, conceptId: event.concept_id },
      };
    }
    case "quiz_open": {
      const round = without(event, "type", "t", "seq");
      return {
        ...clearStage(state),
        board: settle(state.board),
        question: { round, closed: false, answer: NO_ANSWER, answered: null, people: null },
        voided: null,
      };
    }
    case "quiz_progress":
      return state.question?.round.round_id === event.round_id
        ? { ...state, question: { ...state.question, answered: event.answered, people: event.people } }
        : state;
    case "quiz_close": {
      const q = state.question;
      if (event.void) {
        return {
          ...state,
          question: q?.round.round_id === event.round_id ? null : q,
          voided: { roundId: event.round_id, at },
        };
      }
      if (q?.round.round_id !== event.round_id) return state;
      // An answer still on its way did not make it. If it did after all, the result says so.
      const answer: MyAnswer = q.answer.status === "sending" ? { ...q.answer, status: "refused", refusal: "late" } : q.answer;
      return { ...state, question: { ...q, closed: true, answer } };
    }
    case "quiz_reveal": {
      const body = without(event, "type", "t", "seq");
      const q = state.question?.round.round_id === body.round_id ? state.question : null;
      const early = state.reveal?.body.round_id === body.round_id ? state.reveal.result : null;
      return {
        ...state,
        question: null,
        reveal: { body, round: q?.round ?? null, answer: q?.answer ?? null, result: early, onShow: true },
      };
    }
    case "quiz_result": {
      const reveal = state.reveal?.body.round_id === event.round_id ? state.reveal : null;
      if (!reveal) return { ...state, you: event.you ?? state.you };
      const answer: MyAnswer | null = event.answered && reveal.answer && reveal.answer.status !== "locked"
        ? { ...reveal.answer, status: "locked", refusal: null }
        : reveal.answer;
      return { ...state, you: event.you ?? state.you, reveal: { ...reveal, result: event, answer } };
    }
    case "quiz_ack":
      return applyAck(state, event.round_id, event.status, event.choice ?? null, event.text ?? null);
    case "leaderboard":
      return { ...state, leaderboard: { top: event.top, onShow: event.show === true || state.leaderboard.onShow } };
    case "doubts":
      return { ...state, doubts: { ...state.doubts, items: event.items } };
    case "doubt_answer": {
      const answer: DoubtAnswer = { id: event.id, question: event.question, by: event.by, text: event.text };
      return {
        ...state,
        floor: NO_FLOOR, // whoever had it has finished, even when that word was missed
        doubts: {
          ...state.doubts,
          answering: answer,
          answered: [...state.doubts.answered.filter((d) => d.id !== event.id), answer],
        },
      };
    }
    case "doubt_ack":
      return applyDoubtAck(state, event);
    case "my_doubt":
      return applyMyDoubt(state, event, at);
    case "doubt_refused": {
      const { outgoing, aside } = state.doubts;
      const refused = (sent: OutgoingDoubt | null) =>
        sent && event.ref !== undefined && event.ref === sent.ref ? { ...sent, status: "refused" as const, why: event.reason } : sent;
      return { ...state, doubts: { ...state.doubts, outgoing: refused(outgoing), aside: refused(aside) } };
    }
    case "floor": {
      if (event.state === "done") return { ...state, floor: NO_FLOOR };
      const { up, position } = state.hand;
      return {
        ...state,
        floor: { name: event.name, mine: null },
        // The first in the queue has been taken.
        hand: up && position !== null && position > 1 ? { ...state.hand, position: position - 1 } : state.hand,
        doubts: state.doubts.answering ? { ...state.doubts, answering: null } : state.doubts,
      };
    }
    case "floor_yours":
      return {
        ...state,
        floor: { ...state.floor, mine: { seconds: event.seconds, endsAtMs: event.t + event.seconds * 1000, said: false } },
        hand: HAND_DOWN,
      };
    case "hand":
      return { ...state, hand: { up: event.up, position: event.position, asking: null } };
    case "people":
      return { ...state, people: event.count };
    case "names":
      return { ...state, names: event.names };
    case "camera_ok":
      return { ...state, cameraOk: true };
    case "watched":
      return { ...state, watched: readWatched(event) };
    case "reactions":
      return {
        ...state,
        reactions: [...state.reactions, { id: (state.reactions.at(-1)?.id ?? 0) + 1, at, counts: event.counts }].slice(-12),
      };
    case "desk":
      return state.assistant ? { ...state, desk: event } : state;
    case "roster":
      return state.assistant ? { ...state, roster: event } : state;
    case "outline":
      return state.assistant ? { ...state, outline: event } : state;
    case "suggestions":
      return state.assistant ? { ...state, suggestions: readSuggestions(event.items) } : state;
    case "answers":
      return state.assistant ? { ...state, answers: event } : state;
    case "control_refused":
      return { ...state, controlNote: { action: event.action, reason: event.reason, doubtId: event.doubt_id, to: event.to, at } };
    case "control_done":
      return { ...state, controlNote: { action: event.action, reason: null, at } };
    case "control": {
      const oneMoment = event.handover === true && state.phase !== "ended";
      return {
        ...state,
        paused: event.paused,
        ending: event.ending,
        waiting: event.waiting === true && !event.ending,
        speaker: event.ending ? null : sameSpeaker(state.speaker, readSpeaker(event.speaker)),
        guest: event.ending ? null : sameGuest(state.guest, readGuest(event.guest)),
        led: event.led === true,
        written: event.written === true,
        call: event.ending ? null : sameCall(state.call, readCall(event.call)),
        oneMoment,
        oneMomentSince: oneMoment ? (state.oneMomentSince ?? at) : null,
      };
    }
    case "ended":
      return {
        ...over(state),
        ended: {
          podium: event.podium, people: event.people, questions: event.questions, reason: event.reason,
          given: typeof event.given === "boolean" ? event.given : null,
        },
      };
    case "report": {
      const report = without(event, "type", "t", "name");
      return { ...state, report };
    }
    default:
      return state; // a newer server may say things this app does not know
  }
}

function applyAck(
  state: ClassState, roundId: string | null, status: "ok" | "duplicate" | "closed" | "late" | "invalid",
  choice: number | null, text: string | null,
): ClassState {
  const q = state.question;
  if (!q || q.round.round_id !== roundId) return state;
  const mine = q.answer;
  let answer: MyAnswer;
  if (status === "ok" || status === "duplicate") {
    // What the teacher holds is the answer, even when this device sent another one after it.
    const theirs = choice !== null || text !== null;
    answer = {
      status: "locked", choice: theirs ? choice : mine.choice, text: theirs ? text : mine.text, spoken: mine.spoken,
      refusal: null,
    };
  } else if (mine.status === "locked") {
    return state; // a late word about a resend: the answer is in
  } else {
    answer = { ...mine, status: "refused", refusal: status };
  }
  return { ...state, question: { ...q, answer } };
}

/** A text as the class keeps it: single spaces, and no sign that nobody can see (but the two joiners of Indian scripts and emoji). */
export const tidied = (text: string): string => text.replace(/[^\P{C}\t\n\r\u200c\u200d]/gu, "").replace(/\s+/g, " ").trim();
export const sameWords = (a: string, b: string): boolean => tidied(a).toLowerCase() === tidied(b).toLowerCase();

/**
 * The teacher has a doubt, or has looked at it: the same message comes twice
 * for one doubt. It may be about an earlier one than the last this learner sent.
 */
function applyDoubtAck(state: ClassState, { id, ...more }: DoubtAckEvent): ClassState {
  const d = state.doubts;
  const out = d.outgoing;
  const earlier = d.asked[id];
  const isOut = out !== null && (out.id !== null ? out.id === id : earlier === undefined || sameWords(earlier, out.text));
  const outgoing: OutgoingDoubt | null = isOut
    ? { ...out, id, status: lookStatus((more as Partial<DoubtAckEvent>).state) }
    : out;
  const asked = isOut ? { ...d.asked, [id]: out.text } : d.asked;
  if (d.mine.includes(id)) return { ...state, doubts: { ...d, asked, outgoing } };
  // The same words as a doubt already on the list: it counted as a vote for that one.
  const joined = d.items.some((i) => i.id === id);
  return {
    ...state,
    doubts: {
      ...d,
      asked,
      outgoing,
      mine: joined ? d.mine : [...d.mine, id],
      voted: joined && !d.voted.includes(id) ? [...d.voted, id] : d.voted,
    },
  };
}

/** One of this learner's questions, as it stands now: asked a moment ago, answered, or told of anew. */
function applyMyDoubt(state: ClassState, now: MyDoubtEvent, at: number): ClassState {
  const { t, ref, was } = now;
  const d = state.doubts;
  const before = d.own.find((q) => q.id === now.id);
  if (before && before.at > t) return state;
  let question = ownQuestion(now, before, t, ref ?? before?.ref ?? d.own.find((q) => q.id === was)?.ref);
  if (ref !== undefined && ref === d.aside?.ref) question = receipt(question, d.aside, at);
  if (state.phase === "ended") question = folded(question);
  const own = inOrder([...d.own.filter((q) => q.id !== now.id && q.id !== was), question]);
  // The same words as a doubt already on the list: it counted as a vote for that one.
  const joined = now.mine === true && !d.mine.includes(now.id) && !d.voted.includes(now.id) && d.items.some((i) => i.id === now.id);
  const voted = joined ? [...d.voted, now.id] : d.voted;
  return { ...state, doubts: { ...d, ...tookDoubts(d, ref === undefined ? [] : [ref]), own, voted, mine: mineOf(own, voted) } };
}

const folded = (q: OwnQuestion): OwnQuestion => (q.state === "care" && !q.folded ? { ...q, folded: true } : q);
/** One that has not left this device when the class is over will not arrive any more. */
const tooLate = (sent: OutgoingDoubt | null): OutgoingDoubt | null =>
  sent?.status === "sending" && sent.leftAt === null ? { ...sent, status: "not_taken" } : sent;

/**
 * What becomes of the questions when the class is over. What is private is folded: the last page may be looked at
 * together. Only once, however often that is said (`before` = the phase until now): what they open there stays open.
 */
const doubtsOver = (d: ClassDoubts, before: ClassPhase): ClassDoubts =>
  before === "ended"
    ? d
    : { ...d, answering: null, own: d.own.map(folded), outgoing: tooLate(d.outgoing), aside: tooLate(d.aside), keptUntil: null };

/** The class is over: nothing is open any more. The board and the scores stay. */
function over(state: ClassState): ClassState {
  return {
    ...clearStage(state),
    phase: "ended",
    board: settle(state.board),
    question: null,
    voided: null,
    floor: NO_FLOOR,
    hand: HAND_DOWN,
    doubts: doubtsOver(state.doubts, state.phase),
    paused: false,
    waiting: false,
    written: false,
    speaker: null,
    guest: null,
    watched: null,
    controlNote: null,
    ending: false,
    oneMoment: false,
    oneMomentSince: null,
  };
}

/** Who the teacher names as the speaker, when it is a seat a person can hold (never her own, never the face's). */
function readSpeaker(speaker: ClassSpeaker | null | undefined): ClassSpeaker | null {
  if (!speaker || typeof speaker.identity !== "string" || !speaker.identity.startsWith("u_")) return null;
  return { identity: speaker.identity, name: typeof speaker.name === "string" ? speaker.name : "", camera: speaker.camera === true };
}

const sameSpeaker = (before: ClassSpeaker | null, now: ClassSpeaker | null): ClassSpeaker | null =>
  before && now && before.identity === now.identity && before.name === now.name && before.camera === now.camera ? before : now;

function readGuest(guest: ClassGuest | null | undefined): ClassGuest | null {
  if (!guest || typeof guest.identity !== "string" || !guest.identity.startsWith("u_")) return null;
  return { identity: guest.identity, name: typeof guest.name === "string" ? guest.name : "", on: guest.on === true };
}

const sameGuest = (before: ClassGuest | null, now: ClassGuest | null): ClassGuest | null =>
  before && now && before.identity === now.identity && before.name === now.name && before.on === now.on ? before : now;

/** Who looks at the learners' photos now; null = nobody. */
function readWatched(watched: Partial<ClassWatched> | null | undefined): ClassWatched | null {
  const to = (Array.isArray(watched?.to) ? watched.to : []).filter((seat) => typeof seat === "string" && seat !== "");
  return to.length ? { to, every_s: watched?.every_s || 20, spread_s: watched?.spread_s || 2 } : null;
}

const CALLS: readonly string[] = ["step", "topic", "quiz", "questions", "rest", "say"] satisfies ClassCallKind[];

function readCall(call: ClassCall | null | undefined): ClassCall | null {
  if (!call || !CALLS.includes(call.what)) return null;
  return { what: call.what, title: typeof call.title === "string" ? call.title : "", on: call.on === true };
}

/** Only the kinds this app can show. */
const readSuggestions = (items: unknown): Suggestion[] =>
  (Array.isArray(items) ? (items as Suggestion[]) : []).filter((s) => s && typeof s.id === "string" && ["quiz", "say", "step"].includes(s.kind));

const sameCall = (before: ClassCall | null, now: ClassCall | null): ClassCall | null =>
  before && now && before.what === now.what && before.title === now.title && before.on === now.on ? before : now;

// ── time passing ────────────────────────────────────────────────────────────

function applyTick(state: ClassState, at: number, away: boolean): ClassState {
  let next = state;
  const b = state.board;
  if (b.nextAt !== null && at >= b.nextAt && b.pending.length) {
    next = {
      ...next,
      board: {
        ...b,
        ops: [...b.ops, b.pending[0] as BoardOp],
        pending: b.pending.slice(1),
        nextAt: b.pending.length > 1 ? at + WRITE_EVERY_MS : null,
      },
    };
  }
  if (state.reactions.some((r) => at - r.at > REACTION_MS)) {
    next = { ...next, reactions: state.reactions.filter((r) => at - r.at <= REACTION_MS) };
  }
  if (state.voided && at - state.voided.at > VOIDED_MS) next = { ...next, voided: null };
  if (state.controlNote && at - state.controlNote.at > CONTROL_NOTE_MS) next = { ...next, controlNote: null };
  for (const which of ["outgoing", "aside"] as const) {
    const out = state.doubts[which];
    if (out?.status === "sending" && out.leftAt !== null && at - out.leftAt > DOUBT_WAIT_MS && !away && !state.oneMoment) {
      next = { ...next, doubts: { ...next.doubts, [which]: { ...out, status: "not_taken" } } };
    }
  }
  const writing = at <= (state.doubts.keptUntil ?? 0);
  const old = (q: OwnQuestion) =>
    !writing && q.state === "care" && !q.folded && !q.unread && at - (q.seenAt ?? at) > (q.by === "staff" ? PRIVATE_LONGER_MS : PRIVATE_OPEN_MS);
  if (state.doubts.own.some(old)) next = { ...next, doubts: { ...next.doubts, own: next.doubts.own.map((q) => (old(q) ? folded(q) : q)) } };
  const late = (q: OwnQuestion) => unlooked(q) && !q.chased && serverNow(state, at) - q.at > CHASE_AFTER_MS;
  if (state.doubts.own.some(late)) {
    next = {
      ...next, snapshotNeeded: true,
      doubts: { ...next.doubts, own: next.doubts.own.map((q) => (late(q) ? { ...q, chased: true } : q)) },
    };
  }
  const turn = state.floor.mine;
  if (turn && serverNow(state, at) > turn.endsAtMs + TURN_GRACE_MS) next = { ...next, floor: NO_FLOOR };
  return next;
}

// ── the reducer ─────────────────────────────────────────────────────────────

/** Change this learner's own questions: all of them, or one. */
function withOwn(state: ClassState, id: string | null, change: (q: OwnQuestion) => OwnQuestion): ClassState {
  const { own } = state.doubts;
  const next = own.map((q) => (id === null || q.id === id ? change(q) : q));
  return next.every((q, i) => q === own[i]) ? state : { ...state, doubts: { ...state.doubts, own: next } };
}

/** Change what this device calls `ref`, of the messages sent last. */
function withSent(state: ClassState, ref: string, change: (sent: OutgoingDoubt) => OutgoingDoubt): ClassState {
  const { outgoing, aside } = state.doubts;
  const next = { outgoing: outgoing?.ref === ref ? change(outgoing) : outgoing, aside: aside?.ref === ref ? change(aside) : aside };
  return next.outgoing === outgoing && next.aside === aside ? state : { ...state, doubts: { ...state.doubts, ...next } };
}

export function classReducer(state: ClassState, action: ClassAction): ClassState {
  switch (action.type) {
    case "event": {
      const next = applyEvent(state, action.event, action.at);
      return state.oneMoment && !next.oneMoment && next.phase !== "ended" ? sentAnew(next) : next;
    }
    case "answer": {
      const q = state.question;
      if (!q || q.round.round_id !== action.roundId || !canAnswer(state, action.at)) return state;
      const answer: MyAnswer = {
        status: "sending", choice: action.choice ?? null, text: action.text ?? null, spoken: action.spoken === true,
        refusal: null,
      };
      return { ...state, question: { ...q, answer } };
    }
    case "doubt": {
      const { text, ref, about } = action;
      const sent: OutgoingDoubt = { text, spoken: action.spoken === true, leftAt: null, id: null, ref, about, status: "sending" };
      if (about === undefined) return { ...state, doubts: { ...state.doubts, outgoing: sent } };
      const own = state.doubts.own.map((q) => (q.state === "care" && !q.folded ? { ...q, seenAt: action.at } : q));
      return { ...state, doubts: { ...state.doubts, own, aside: sent, keptUntil: null } };
    }
    case "doubt_left":
      return withSent(state, action.ref, (sent) => (sent.status === "sending" && sent.leftAt === null ? { ...sent, leftAt: action.at } : sent));
    case "doubt_retry":
      return withSent(state, action.ref, (sent) => (sent.status === "not_taken" ? { ...sent, status: "sending", leftAt: null, seen: false } : sent));
    case "answer_read":
      return withSent(
        withOwn(state, action.id, (q) => (q.unread ? { ...q, unread: false, seenAt: action.at } : q)),
        action.id, (sent) => (sent.seen ? sent : { ...sent, seen: true }),
      );
    case "answer_closed": {
      const next = withOwn(state, action.id, (q) => (q.closed ? q : { ...q, closed: true, unread: false }));
      const { aside } = next.doubts;
      // What they wrote there and did not arrive goes with it. One on its way still goes, and is heard of only if it does not arrive.
      const going = aside?.status === "sending" ? { ...aside, closed: true } : null;
      return { ...next, doubts: { ...next.doubts, aside: going, keptUntil: null } };
    }
    case "private_opened":
      return withOwn(state, null, (q) => (q.folded ? { ...q, folded: false, seenAt: action.at } : q));
    case "private_kept": {
      // Where nothing they wrote could go under with it, it is open for as long as when they only read it.
      const keptUntil = action.at + (action.empty ? PRIVATE_OPEN_MS : PRIVATE_LONGER_MS);
      const noted = Math.abs(keptUntil - (state.doubts.keptUntil ?? 0)) < TYPED_EVERY_MS;
      return noted ? state : { ...state, doubts: { ...state.doubts, keptUntil } };
    }
    case "doubt_again":
      return withOwn(state, action.id, (q) => (q.more ? { ...q, more: false } : q));
    case "upvote": {
      const d = state.doubts;
      if (d.voted.includes(action.doubtId) || d.mine.includes(action.doubtId)) return state;
      return { ...state, doubts: { ...d, voted: [...d.voted, action.doubtId] } };
    }
    case "hand":
      return { ...state, hand: { ...state.hand, asking: action.up } };
    case "turn_done":
      return state.guest ? { ...state, guest: null } : state;
    case "floor_said":
      return state.floor.mine ? { ...state, floor: { ...state.floor, mine: { ...state.floor.mine, said: true } } } : state;
    case "connected":
    case "teacher_joined":
      if (state.phase === "ended") return state;
      // The numbers may start anywhere from here (another server; a class opened anew counts from 1 again).
      return sentAnew(state.snapshotNeeded && state.lastSeq === null ? state : { ...state, snapshotNeeded: true, lastSeq: null });
    case "teacher_left":
      return state.phase === "ended" || state.oneMoment
        ? state
        : { ...state, oneMoment: true, oneMomentSince: action.at };
    case "clock":
      return withClock(state, action.serverMs, action.at);
    case "over":
      return state.ended
        ? state
        : { ...over(state), ended: { podium: [], people: null, questions: null, reason: action.reason, given: action.given ?? null } };
    case "report": {
      const { report } = action;
      if (report.state !== "ended") return state;
      return {
        ...over(state),
        ended: {
          podium: report.podium.length ? report.podium : (state.ended?.podium ?? []),
          people: state.ended?.people ?? null,
          questions: report.questions ?? state.ended?.questions ?? null,
          reason: report.end_reason ?? state.ended?.reason ?? null,
          given: report.given ?? state.ended?.given ?? null,
        },
        report: report.result ? { ...report.result, asked: report.asked ?? state.report?.asked } : state.report,
      };
    }
    case "tick":
      return applyTick(state, action.at, action.away === true);
  }
}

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
  type LeaderRow,
  type MyClassReport,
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

export interface ClassDoubts {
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
}

export interface OutgoingDoubt {
  text: string;
  spoken: boolean;
  sentAt: number;
  /** Known once the teacher has it. */
  id: string | null;
  /**
   * waiting = the teacher has it, and the room sees it once it has been looked at;
   * sent = it is on the room's list; held = it is kept for the human teacher and
   * not taken in the class; not_taken = no answer from the teacher (three are open
   * already, or it is not a question): offer to try again.
   */
  status: "sending" | "waiting" | "sent" | "held" | "not_taken";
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
  /** A person leads the class: the AI teacher is quiet until she is called. */
  led: boolean;
  /** What she was called for; null when she is not. */
  call: ClassCall | null;
  /** Assistants only: the last thing the teacher said about what they asked for. Goes away by itself. */
  controlNote: { action: string; reason: string | null; at: number } | null;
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
  | { type: "doubt"; text: string; spoken?: boolean; at: number }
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
  | { type: "tick"; at: number };

/** Elements tied to no sentence appear this far apart, as in the one-to-one lesson. */
export const WRITE_EVERY_MS = 900;
const REACTION_MS = 4000;
const CONTROL_NOTE_MS = 6000;
const VOIDED_MS = 6000;
/** No word from the teacher about a doubt after this long: it was not taken. */
const DOUBT_WAIT_MS = 6000;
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
    doubts: { items: [], answering: null, answered: [], mine: [], voted: [], asked: {}, outgoing: null },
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
export function doubtsLeft(state: Pick<ClassState, "doubts">): number {
  const answered = new Set(state.doubts.answered.map((d) => d.id));
  return Math.max(0, MAX_OPEN_DOUBTS_PER_LEARNER - state.doubts.mine.filter((id) => !answered.has(id)).length);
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
    doubts: doubtsFromSnapshot(state.doubts, snap, doubtsOn, at),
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
    call: over ? null : sameCall(state.call, readCall(snap.call)),
    oneMoment: snap.handover === true && !over,
    oneMomentSince: snap.handover === true && !over ? (state.oneMomentSince ?? at) : null,
    ending: over ? false : state.ending,
  };
}

const lookStatus = (look: DoubtLook | undefined): OutgoingDoubt["status"] =>
  look === "waiting" ? "waiting" : look === "held" ? "held" : "sent";

/**
 * The room's list, and this learner's own open doubts as the teacher holds them. What this learner voted
 * for or typed only this device knows; which doubts are its own it learns again here after a reload.
 */
function doubtsFromSnapshot(mine: ClassDoubts, snap: SnapshotEvent, doubtsOn: boolean, at: number): ClassDoubts {
  const base = { ...mine, items: snap.doubts, answering: doubtsOn ? mine.answering : null };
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
    if (last) outgoing = { text: last.text, spoken: false, sentAt: at, id: last.id, status: lookStatus(last.state) };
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
 * report, and the teacher's goodbye, which she says after the ending.
 */
const AFTER_THE_END: ReadonlySet<string> = new Set(["ended", "report", "say"]);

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
        doubts: doubts || !state.doubts.answering ? state.doubts : { ...state.doubts, answering: null },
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
    case "control_refused":
      return { ...state, controlNote: { action: event.action, reason: event.reason, at } };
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

const sameWords = (a: string, b: string): boolean => a.trim().toLowerCase() === b.trim().toLowerCase();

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
    doubts: { ...state.doubts, answering: null },
    paused: false,
    waiting: false,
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

function applyTick(state: ClassState, at: number): ClassState {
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
  const out = state.doubts.outgoing;
  if (out?.status === "sending" && at - out.sentAt > DOUBT_WAIT_MS) {
    next = { ...next, doubts: { ...next.doubts, outgoing: { ...out, status: "not_taken" } } };
  }
  const turn = state.floor.mine;
  if (turn && serverNow(state, at) > turn.endsAtMs + TURN_GRACE_MS) next = { ...next, floor: NO_FLOOR };
  return next;
}

// ── the reducer ─────────────────────────────────────────────────────────────

export function classReducer(state: ClassState, action: ClassAction): ClassState {
  switch (action.type) {
    case "event":
      return applyEvent(state, action.event, action.at);
    case "answer": {
      const q = state.question;
      if (!q || q.round.round_id !== action.roundId || !canAnswer(state, action.at)) return state;
      const answer: MyAnswer = {
        status: "sending", choice: action.choice ?? null, text: action.text ?? null, spoken: action.spoken === true,
        refusal: null,
      };
      return { ...state, question: { ...q, answer } };
    }
    case "doubt":
      return {
        ...state,
        doubts: {
          ...state.doubts,
          outgoing: { text: action.text, spoken: action.spoken === true, sentAt: action.at, id: null, status: "sending" },
        },
      };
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
      // The numbers may start anywhere from here (another server; a class opened anew counts from 1 again).
      return state.phase === "ended" || (state.snapshotNeeded && state.lastSeq === null)
        ? state
        : { ...state, snapshotNeeded: true, lastSeq: null };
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
        report: report.result ?? state.report,
      };
    }
    case "tick":
      return applyTick(state, action.at);
  }
}

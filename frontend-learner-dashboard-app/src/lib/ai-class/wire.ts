/**
 * What travels between this device and the teacher, without the room itself:
 * which incoming messages count, and when outgoing ones may go. Pure: time is
 * passed in.
 */
import {
  ANSWER_RESEND_MS, CLASS_BIG_TOPIC, CLASS_TOPIC, HELLO_EVERY_MS, TEACHER_IDENTITY, type ClassBroadcastEvent,
  type ClassEvent, type ClassOutgoing, type ClassPrivateEvent,
} from "./protocol";

// ── incoming ────────────────────────────────────────────────────────────────

const FOR_EVERYONE: Record<ClassBroadcastEvent["type"], true> = {
  phase: true, board: true, say: true, quiz_open: true, quiz_progress: true, quiz_close: true, quiz_reveal: true,
  leaderboard: true, doubts: true, doubt_answer: true, floor: true, people: true, reactions: true, progress: true,
  control: true, ended: true, names: true, watched: true,
};
const FOR_ME: Record<ClassPrivateEvent["type"], true> = {
  snapshot: true, quiz_ack: true, quiz_result: true, doubt_ack: true, hand: true, floor_yours: true, report: true,
  desk: true, roster: true, outline: true, suggestions: true, control_refused: true, control_done: true, camera_ok: true,
  look: true, looking: true, my_doubt: true, doubt_refused: true, answers: true,
};
const knows = (table: object, key: string) => Object.prototype.hasOwnProperty.call(table, key);

/**
 * One message from the room as a class event, or null when it must be dropped:
 * not from the teacher (or from nobody known), another topic, not JSON, not an
 * object, or a kind of event this app does not know.
 */
export function readClassMessage(message: {
  from: string | null | undefined;
  topic: string | null | undefined;
  data: Uint8Array | string;
}): ClassEvent | null {
  if (message.from !== TEACHER_IDENTITY) return null;
  if (message.topic !== CLASS_TOPIC && message.topic !== CLASS_BIG_TOPIC) return null;
  let body: unknown;
  try {
    body = JSON.parse(typeof message.data === "string" ? message.data : new TextDecoder().decode(message.data));
  } catch {
    return null;
  }
  if (typeof body !== "object" || body === null || Array.isArray(body)) return null;
  const { type, seq } = body as { type?: unknown; seq?: unknown };
  if (typeof type !== "string") return null;
  const numbered = typeof seq === "number" && Number.isFinite(seq);
  if (knows(FOR_EVERYONE, type) ? !numbered : !knows(FOR_ME, type) || (type === "snapshot" && !numbered)) return null;
  return body as ClassEvent;
}

export const encodeClassMessage = (message: ClassOutgoing): Uint8Array<ArrayBuffer> =>
  new TextEncoder().encode(JSON.stringify(message));

// ── outgoing ────────────────────────────────────────────────────────────────

/** The teacher ignores a device after 12 messages in 5 seconds: count a little wider than that. */
const WINDOW_MS = 5500;
const MOST = 12;
/** Room left for answers and `hello` when the rest is busy. */
const MOST_ORDINARY = 8;
const MOST_REACTIONS = 5;

/** A question the teacher has not confirmed goes again after this long. */
const ASK_RESEND_MS = 2_500;

type Answer = Extract<ClassOutgoing, { type: "answer" }>;
export type Ask = Extract<ClassOutgoing, { type: "doubt" }>;
/** Said once. (An answer, a question and `hello` go until the teacher has them.) */
export type Once = Exclude<ClassOutgoing, { type: "answer" | "doubt" | "hello" }>;

/**
 * Everything this device wants to say, under one send budget. `due(now)` gives
 * the messages to send now; call it often (and right after adding something).
 * - an answer goes at once and again every 1.2 s until `setAnswer(null)`;
 * - a question goes at once and again every 2.5 s for as long as `setAsks` names it: under
 *   the same `ref`, by which the teacher knows that it is the same one;
 * - `hello` goes at most once a second while `wantHello` is on;
 * - the rest waits for room, in order; a reaction with no room is dropped.
 */
export class Outbox {
  wantHello = false;
  private sentAt: number[] = [];
  private helloAt = -Infinity;
  private answer: { message: Answer; at: number } | null = null;
  private asks: { message: Ask; at: number }[] = [];
  private queue: ClassOutgoing[] = [];
  private reactions: ClassOutgoing[] = [];

  /** The answer the teacher has not confirmed; null once it is confirmed or the question is over. */
  setAnswer(message: Answer | null): void {
    if (!message) this.answer = null;
    else if (this.answer?.message !== message) this.answer = { message, at: -Infinity };
  }

  /** The questions the teacher has not confirmed: all of them, each time. */
  setAsks(messages: Ask[]): void {
    this.asks = messages.map((message) => this.asks.find((ask) => ask.message.ref === message.ref) ?? { message, at: -Infinity });
  }

  add(message: Once): void {
    (message.type === "reaction" ? this.reactions : this.queue).push(message);
  }

  /** A message could not be sent: it goes first when there is a connection again. (Not one that goes again anyway, or a reaction.) */
  giveBack(message: ClassOutgoing): void {
    if (message.type !== "answer" && message.type !== "doubt" && message.type !== "hello" && message.type !== "reaction") this.queue.unshift(message);
  }

  /** A new connection: whatever was said on the old one may not have arrived. */
  connected(): void {
    this.helloAt = -Infinity;
    if (this.answer) this.answer.at = -Infinity;
  }

  due(now: number): ClassOutgoing[] {
    this.sentAt = this.sentAt.filter((t) => now - t < WINDOW_MS);
    const out: ClassOutgoing[] = [];
    const take = (message: ClassOutgoing, most: number): boolean => {
      if (this.sentAt.length >= most) return false;
      this.sentAt.push(now);
      out.push(message);
      return true;
    };
    if (this.answer && now - this.answer.at >= ANSWER_RESEND_MS && take(this.answer.message, MOST)) this.answer.at = now;
    if (this.wantHello && now - this.helloAt >= HELLO_EVERY_MS && take({ type: "hello" }, MOST)) this.helloAt = now;
    for (const ask of this.asks) if (now - ask.at >= ASK_RESEND_MS && take(ask.message, MOST_ORDINARY)) ask.at = now;
    while (this.queue.length && take(this.queue[0] as ClassOutgoing, MOST_ORDINARY)) this.queue.shift();
    for (const reaction of this.reactions) take(reaction, MOST_REACTIONS);
    this.reactions = [];
    return out;
  }

  clear(): void {
    this.wantHello = false;
    this.answer = null;
    this.asks = [];
    this.queue = [];
    this.reactions = [];
  }
}

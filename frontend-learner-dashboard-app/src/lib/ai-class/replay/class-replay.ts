/**
 * A class that is over, given again: an `AiClassController` driven by its recording, so that the class screen shows
 * it exactly as it was. Whoever watches answers the questions themselves; everything else goes as it went.
 */
import { classReducer, initialClassState, serverNow, type ClassAction, type ClassState, type OpenQuestion } from "../class-state";
import { NO_ASSIST, NO_TURN, type AiClassController, type ClassDetails, type ClassSpeakerView } from "../controller";
import type { ClassEvent, QuizRevealEvent } from "../protocol";
import type { ReplayMedia } from "./media";
import { endOf, type ReadyRecording, type RecordedEvent } from "./plan";

const TICK_MS = 50;
export const SPEEDS = [1, 1.25, 1.5, 2] as const;

export interface ReplayClock {
  /** Server time shown now, and where the recording begins and ends. */
  at: number;
  from: number;
  to: number;
  playing: boolean;
  /** Playing, and held until a sound or a picture has loaded. */
  loading: boolean;
  speed: number;
  over: boolean;
}

export interface ReplayView {
  controller: AiClassController;
  clock: ReplayClock;
}

type OwnAnswer = { choice: number | null; text: string | null; spoken: boolean };

/** One opening of one question: a question taken back is asked again under the same id. */
const opening = (q: Pick<OpenQuestion["round"], "round_id" | "opens_at_ms">): string => `${q.round_id}@${q.opens_at_ms}`;

/** Whether an answer was right, where that can be told here; null where the teacher would have had to mark it. */
export function marked(answer: OwnAnswer, reveal: Pick<QuizRevealEvent, "kind" | "correct_index" | "correct_text">): boolean | null {
  if (answer.choice !== null) return reveal.correct_index === null ? null : answer.choice === reveal.correct_index;
  if (reveal.kind !== "numeric" || !answer.text || !reveal.correct_text) return null;
  const number = (s: string) => parseFloat(s.replace(/,/g, ""));
  const [mine, right] = [number(answer.text), number(reveal.correct_text)];
  return Number.isNaN(mine) || Number.isNaN(right) ? null : Math.abs(mine - right) <= Math.abs(right) * 0.01;
}

export class ClassReplay {
  private readonly events: RecordedEvent[];
  private readonly from: number;
  private readonly to: number;
  private state: ClassState = initialClassState();
  private next = 0;
  private at: number;
  /** When the clock was last read, while it runs. */
  private readAt: number | null = null;
  private loading = false;
  private speed = 1;
  private speaking = false;
  private camera = false;
  private screen = false;
  private jumps = 0;
  private timer: ReturnType<typeof setInterval> | null = null;
  private readonly own = new Map<string, OwnAnswer>();
  private readonly listeners = new Set<() => void>();
  private readonly details: ClassDetails;
  private view: ReplayView;

  constructor(
    recording: ReadyRecording,
    private readonly media: ReplayMedia,
    private readonly myName: string | null = null,
    private readonly read: () => number = () => performance.now(),
  ) {
    this.events = recording.events;
    this.from = recording.from_ms;
    this.to = Math.round(endOf(recording));
    this.at = this.from;
    const c = recording.class;
    this.details = {
      title: c.title, teacherName: c.teacher_name, teacherAvatarFileId: c.teacher_avatar_file_id, language: c.language,
      minutes: c.minutes, startsAtMs: c.starts_at_ms, recorded: true, replay: true, camera: "off", showNames: false,
    };
    this.catchUp();
    this.view = this.build();
  }

  subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };
  get = (): ReplayView => this.view;

  start(): void {
    this.timer ??= setInterval(this.tick, TICK_MS);
  }

  stop(): void {
    if (this.timer !== null) clearInterval(this.timer);
    this.timer = null;
    this.readAt = null;
    this.media.stop();
  }

  // ── what the player's buttons do ─────────────────────────────────────────

  /** Call it from a tap: the same tap unlocks sound. */
  play = (): void => {
    this.media.unlock();
    if (this.at >= this.to) this.seek(this.from);
    this.readAt = this.read();
    this.tell();
  };

  pause = (): void => {
    this.readAt = null;
    this.loading = false;
    this.media.follow(this.at, false, this.speed);
    this.tell();
  };

  seek = (to: number): void => {
    const at = Math.min(this.to, Math.max(this.from, to));
    if (at < this.at) {
      // Back: the class is built again up to there. A question that comes again may be answered again.
      this.state = initialClassState();
      this.next = 0;
      for (const [key] of this.own) if (Number(key.slice(key.lastIndexOf("@") + 1)) >= at) this.own.delete(key);
    }
    this.at = at;
    this.catchUp();
    // The board begins afresh: what was drawn of a later moment must not stay on it.
    this.jumps += 1;
    this.state = { ...this.state, board: { ...this.state.board, key: `b${this.jumps * 100_000}` }, reactions: [] };
    if (this.readAt !== null) this.readAt = this.read();
    this.media.follow(this.at, false, this.speed);
    this.tell();
  };

  setSpeed = (speed: number): void => {
    this.speed = speed;
    this.tell();
  };

  // ── time ─────────────────────────────────────────────────────────────────

  private tick = (): void => {
    if (this.readAt === null) {
      this.look(); // a picture may have loaded since
      return;
    }
    const now = this.read();
    const wanted = Math.min(this.to, this.at + (now - this.readAt) * this.speed);
    this.readAt = now;
    this.loading = !this.media.follow(wanted, true, this.speed);
    if (this.loading) {
      this.tell();
      return;
    }
    this.at = wanted;
    // One event at a time, each on the screen before the next, as in a real class.
    const due = this.events[this.next];
    if (due && due.t <= this.at) this.apply(due);
    else this.reduce({ type: "tick", at: this.at });
    if (this.at >= this.to && this.next >= this.events.length) this.pause();
    this.look();
    this.tell();
  };

  private look(): void {
    const [speaking, camera, screen] = [this.media.teacherSpeaking(), this.media.shows("camera"), this.media.shows("screen")];
    if (speaking === this.speaking && camera === this.camera && screen === this.screen) return;
    Object.assign(this, { speaking, camera, screen });
    this.tell();
  }

  /** Everything up to this moment, at once. */
  private catchUp(): void {
    for (let e = this.events[this.next]; e && e.t <= this.at; e = this.events[this.next]) {
      this.writeUntil(e.t);
      this.apply(e);
    }
    this.writeUntil(this.at);
  }

  /** What is written on the board bit by bit, as far as it would have got. */
  private writeUntil(at: number): void {
    for (let due = this.state.board.nextAt; due !== null && due <= at; due = this.state.board.nextAt) {
      this.reduce({ type: "tick", at: due });
      if (this.state.board.nextAt === due) break;
    }
    this.reduce({ type: "tick", at });
  }

  private apply(event: RecordedEvent): void {
    this.next += 1;
    this.reduce({ type: "event", event: event as ClassEvent, at: event.t });
    if (event.type === "quiz_open") {
      const own = this.own.get(opening(event));
      if (own) this.putAnswer(event.round_id, own, event.t);
    }
    if (event.type === "quiz_reveal") {
      const { reveal } = this.state;
      const own = reveal?.round ? this.own.get(opening(reveal.round)) : undefined;
      if (own) {
        this.reduce({
          type: "event", at: event.t,
          event: {
            type: "quiz_result", t: event.t, round_id: event.round_id, answered: true, correct: marked(own, event), gained: 0,
            hint: null, you: null,
          },
        });
      }
    }
  }

  private reduce(action: ClassAction): void {
    this.state = classReducer(this.state, action);
  }

  // ── what whoever watches does ────────────────────────────────────────────

  private putAnswer(roundId: string, own: OwnAnswer, at: number): void {
    this.reduce({ type: "answer", roundId, choice: own.choice ?? undefined, text: own.text ?? undefined, spoken: own.spoken, at });
    this.reduce({ type: "event", at, event: { type: "quiz_ack", t: at, round_id: roundId, status: "ok", choice: own.choice, text: own.text } });
  }

  private answer: AiClassController["answer"] = (given) => {
    const round = this.state.question?.round;
    if (!round || this.own.has(opening(round))) return;
    const own: OwnAnswer = "choice" in given
      ? { choice: given.choice, text: null, spoken: false }
      : { choice: null, text: given.text.trim(), spoken: given.spoken === true };
    if (own.choice === null && !own.text) return;
    this.own.set(opening(round), own);
    this.putAnswer(round.round_id, own, this.at);
    this.tell();
  };

  // ── the controller ───────────────────────────────────────────────────────

  private tell(): void {
    this.view = this.build();
    this.listeners.forEach((listener) => listener());
  }

  private static mounter = (el: HTMLVideoElement | null): ClassSpeakerView["mount"] => (container) => {
    if (container && el) container.replaceChildren(el);
    else el?.remove();
  };
  private mountCamera: ClassSpeakerView["mount"] | null = null;
  private mountScreen: ClassSpeakerView["mount"] | null = null;
  private nothing = (): void => undefined;
  private nothingYet = async (): Promise<void> => undefined;
  private noWords = async (): Promise<string> => "";
  private now = (): number => serverNow(this.state, this.at);
  private noSound = (): null => null;

  private build(): ReplayView {
    this.mountCamera ??= ClassReplay.mounter(this.media.camera);
    this.mountScreen ??= ClassReplay.mounter(this.media.screen);
    const { nothing, nothingYet } = this;
    return {
      controller: {
        stage: "in", connection: "connected", problem: null, refusal: null, door: null, details: this.details, role: "learner",
        myName: this.myName, seen: false, state: this.state, reportStatus: "none", summary: null, summaryStatus: "none", signal: "good", heard: false,
        ownSound: this.noSound, soundBlocked: false, voiceLeft: false, teacherSpeaking: this.speaking,
        face: { status: "none", mount: nothing },
        speakerView: {
          video: this.camera && this.state.speaker !== null, mount: this.mountCamera,
          screen: this.screen && this.state.speaker !== null, mountScreen: this.mountScreen,
        },
        assist: NO_ASSIST, ownTurn: NO_TURN, serverNow: this.now, join: nothingYet, retry: nothing, answer: this.answer,
        askDoubt: nothing, tryAgain: nothing, readAnswer: nothing, closeAnswer: nothing, openPrivate: nothing, keepPrivate: nothing, askAgain: nothing, upvote: nothing, setHand: nothing, sayOnFloor: nothing, tellCamera: nothing, react: nothing, transcribe: this.noWords,
        unblockSound: nothingYet, leave: nothing,
      },
      clock: {
        at: Math.round(this.at), from: this.from, to: this.to, playing: this.readAt !== null, loading: this.loading, speed: this.speed,
        over: this.at >= this.to,
      },
    };
  }
}

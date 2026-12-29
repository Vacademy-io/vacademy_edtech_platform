/**
 * Development only: an `AiClassController` that replays a recorded class. No
 * server, no room, no sound. What the learner does here gets a made-up reply
 * the way the teacher would give it; the class itself goes on as recorded.
 */
import { classReducer, initialClassState, serverNow, type ClassAction, type ClassState } from "../class-state";
import { NO_ASSIST, NO_SPEAKER_VIEW, NO_TURN, type AiClassController, type ClassDetails, type ClassDoor, type ReportStatus } from "../controller";
import type {
  ClassBroadcastEvent, ClassEvent, ClassPrivateEvent, ClassStatus, DoubtItem, MyClassReport, QuizResultEvent,
} from "../protocol";
import type { ReplaySettings } from "./hash";

/** The parts of the recording that are used. */
export interface Recording {
  class: { title: string; teacher_name: string; teacher_avatar_file_id: string | null; language: string; starts_at_ms: number; minutes: number };
  seats: Record<string, { events: [number, ClassEvent][] }>;
  http: { status_before_the_doors_open: { body: ClassStatus }; my_report_after_the_class: Record<string, { body: MyClassReport }> };
}

const TICK_MS = 50;
const REPLY_MS = 350;
/** About how fast she speaks, to show the "speaking" sign. */
const CHARS_A_SECOND = 15;
const PREVIEW_SPEECH = "Speed tells us how fast something is moving.";

type Shown = Pick<
  AiClassController,
  "stage" | "connection" | "problem" | "refusal" | "door" | "details" | "myName" | "state" | "reportStatus" | "teacherSpeaking"
>;

export class ReplayController {
  private readonly events: [number, ClassEvent][];
  /** Server time of second 0 of the recording. */
  private readonly zeroMs: number;
  private next = 0;
  private startedAt = 0;
  private from: number;
  private timers = new Set<ReturnType<typeof setTimeout>>();
  private listeners = new Set<() => void>();
  private shown: Shown;
  private controller: AiClassController;
  private speakingUntil = 0;
  /** Doubts asked here: the recorded lists do not know them. */
  private ownDoubts: DoubtItem[] = [];
  private ownVotes = new Set<string>();
  private ownAnswers = new Map<string, { choice: number | null }>();

  constructor(
    private readonly recording: Recording,
    private readonly settings: ReplaySettings,
    private readonly clock: () => number = () => Date.now(),
  ) {
    this.events = recording.seats[settings.seat]?.events ?? [];
    const timed = this.events.find(([, e]) => "t" in e);
    this.zeroMs = timed ? timed[1].t - timed[0] * 1000 : recording.class.starts_at_ms;
    this.from = settings.from;
    const { class: c } = recording;
    const details: ClassDetails = {
      title: c.title, teacherName: c.teacher_name, teacherAvatarFileId: c.teacher_avatar_file_id, language: c.language,
      minutes: c.minutes, startsAtMs: c.starts_at_ms, recorded: false, replay: false, camera: "off", showNames: false,
    };
    this.shown = {
      stage: "in", connection: "connected", problem: null, refusal: null, door: null, details,
      myName: recording.http.my_report_after_the_class[settings.seat]?.body.name ?? null,
      state: initialClassState(), reportStatus: "none", teacherSpeaking: false,
    };
    this.controller = this.build();
  }

  subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };

  get = (): AiClassController => this.controller;

  start(): void {
    if (this.settings.door) this.standAtTheDoor();
    else this.play();
  }

  stop(): void {
    this.timers.forEach((timer) => clearTimeout(timer));
    this.timers.clear();
  }

  // ── time ─────────────────────────────────────────────────────────────────

  /** Second of the recording now. */
  private second = (): number => this.from + ((this.clock() - this.startedAt) / 1000) * this.settings.speed;

  /** The "device" clock of the replay: the recorded server's own time, moving at the chosen speed. */
  private now = (): number => this.zeroMs + (this.startedAt ? this.second() : this.from) * 1000;

  private play(): void {
    this.startedAt = this.clock();
    this.show({ stage: "in", connection: "connected", door: null });
    // Everything before the start, at once.
    let state = this.shown.state;
    while (this.next < this.events.length && (this.events[this.next] as [number, ClassEvent])[0] <= this.from) {
      const [at, event] = this.events[this.next] as [number, ClassEvent];
      this.next += 1;
      if (this.leftOut(event)) continue;
      state = classReducer(state, { type: "event", event: this.adjusted(event), at: this.zeroMs + at * 1000 });
      // Lines tied to no sentence are written over time: that time has passed.
      for (let i = 0; i < 6; i += 1) state = classReducer(state, { type: "tick", at: this.zeroMs + at * 1000 + i * 1000 });
    }
    this.show({ state, ...this.stageFor(state) });
    this.step();
  }

  /** One event per turn of the event loop, one render each, as in a real room. */
  private step = (): void => {
    const due = this.events[this.next];
    if (due && due[0] <= this.second()) {
      this.next += 1;
      if (!this.leftOut(due[1])) this.apply(this.adjusted(due[1]));
      this.later(0, this.step);
      return;
    }
    this.dispatch({ type: "tick", at: this.now() });
    this.show({ teacherSpeaking: this.second() < this.speakingUntil });
    this.later(TICK_MS, this.step);
  };

  private later(ms: number, run: () => void): void {
    const timer = setTimeout(() => {
      this.timers.delete(timer);
      run();
    }, ms);
    this.timers.add(timer);
  }

  // ── the recording, and what is done here ─────────────────────────────────

  private leftOut(event: ClassEvent): boolean {
    if (event.type === "quiz_ack") return !this.settings.answers || this.ownAnswers.has(event.round_id ?? "");
    return false;
  }

  /** A recorded event as it would have been with what this person did. */
  private adjusted(event: ClassEvent): ClassEvent {
    if (event.type === "doubts") {
      const known = new Set(event.items.map((d) => d.id));
      const items = event.items.map((d) => (this.ownVotes.has(d.id) ? { ...d, votes: d.votes + 1 } : d));
      return { ...event, items: [...items, ...this.ownDoubts.filter((d) => !known.has(d.id))] };
    }
    if (event.type === "quiz_result") return this.resultFor(event);
    return event;
  }

  private resultFor(event: QuizResultEvent): QuizResultEvent {
    const own = this.ownAnswers.get(event.round_id);
    const { reveal } = this.shown.state;
    if (own) {
      const correct = reveal?.body.correct_index == null ? null : own.choice === reveal.body.correct_index;
      return { ...event, answered: true, correct, gained: correct ? 640 : 0 };
    }
    return this.settings.answers ? event : { ...event, answered: false, correct: null, gained: 0 };
  }

  private apply(event: ClassEvent): void {
    if (event.type === "say") this.speakingUntil = this.second() + event.text.length / CHARS_A_SECOND;
    this.dispatch({ type: "event", event, at: this.now() });
    this.show(this.stageFor(this.shown.state));
  }

  private stageFor(state: ClassState): Partial<Shown> {
    if (state.phase !== "ended") return {};
    const reportStatus: ReportStatus = state.report ? "ready" : "loading";
    return { stage: "over", reportStatus };
  }

  /** A made-up word from the teacher to this learner. */
  private reply(event: ClassPrivateEvent): void {
    this.later(REPLY_MS, () => this.apply(event));
  }

  /** A made-up event for everyone, numbered between two recorded ones so that none looks missed. */
  private broadcast(make: (envelope: { t: number; seq: number }) => ClassBroadcastEvent): void {
    this.later(REPLY_MS, () => {
      const last = this.shown.state.lastSeq ?? 0;
      this.apply(make({ t: this.now(), seq: (last + Math.floor(last) + 1) / 2 }));
    });
  }

  private build(): AiClassController {
    return {
      ...this.shown,
      role: "learner",
      seen: false,
      soundBlocked: false,
      signal: "good",
      heard: true,
      ownSound: () => null,
      voiceLeft: true,
      face: { status: "none", mount: this.nothing },
      speakerView: NO_SPEAKER_VIEW,
      assist: NO_ASSIST,
      ownTurn: NO_TURN,
      summary: null,
      summaryStatus: "none",
      serverNow: this.serverNow,
      join: this.join,
      retry: this.retry,
      answer: this.answer,
      askDoubt: this.askDoubt,
      tryAgain: this.nothing,
      readAnswer: this.nothing,
      closeAnswer: this.nothing,
      openPrivate: this.nothing,
      keepPrivate: this.nothing,
      askAgain: this.nothing,
      upvote: this.upvote,
      setHand: this.setHand,
      sayOnFloor: this.sayOnFloor,
      tellCamera: () => undefined,
      react: this.react,
      transcribe: this.transcribe,
      unblockSound: this.nothingYet,
      leave: this.leave,
    };
  }

  private nothing = (): void => undefined;
  private nothingYet = async (): Promise<void> => undefined;
  private serverNow = (): number => serverNow(this.shown.state, this.now());

  private join = async (): Promise<void> => {
    if (this.shown.stage !== "ready" && this.shown.stage !== "left") return;
    this.show({ stage: "joining" });
    this.later(REPLY_MS, () => {
      this.from = this.startedAt && !this.settings.door ? this.second() : this.settings.from;
      this.play();
    });
  };

  private retry = (): void => {
    if (this.shown.stage === "error") this.standAtTheDoor("ready");
  };

  private answer: AiClassController["answer"] = (given) => {
    const round = this.shown.state.question?.round;
    if (!round) return;
    const choice = "choice" in given ? given.choice : null;
    const text = "text" in given ? given.text.trim() : null;
    if (choice === null && !text) return;
    const spoken = "spoken" in given && given.spoken === true;
    const taken = this.dispatch({
      type: "answer", roundId: round.round_id, choice: choice ?? undefined, text: text ?? undefined, spoken, at: this.now(),
    });
    if (!taken) return;
    this.ownAnswers.set(round.round_id, { choice });
    this.reply({ type: "quiz_ack", t: this.now(), round_id: round.round_id, status: "ok", choice, text });
  };

  private askDoubt = (said: string, spoken = false): void => {
    const text = said.trim();
    if (!text) return;
    const id = `own-${this.ownDoubts.length + 1}`;
    const by = (this.shown.myName ?? "").split(" ")[0] ?? "";
    this.ownDoubts.push({ id, text, by, votes: 0, spoken, answered: false });
    this.dispatch({ type: "doubt", text, spoken, at: this.now() });
    this.reply({ type: "doubt_ack", t: this.now(), id, state: "shown" });
    this.tellDoubts();
  };

  /** The list again, with what was asked and voted here (`adjusted` puts it in). */
  private tellDoubts(): void {
    this.broadcast((envelope) => {
      const own = new Set(this.ownDoubts.map((d) => d.id));
      const recorded = this.shown.state.doubts.items.filter((d) => !own.has(d.id));
      return { ...envelope, type: "doubts", items: [...recorded, ...this.ownDoubts] };
    });
  }

  private upvote = (doubtId: string): void => {
    if (!this.dispatch({ type: "upvote", doubtId, at: this.now() })) return;
    this.later(REPLY_MS, () => {
      this.ownVotes.add(doubtId);
      const items = this.shown.state.doubts.items.map((d) => (d.id === doubtId ? { ...d, votes: d.votes + 1 } : d));
      const last = this.shown.state.lastSeq ?? 0;
      this.apply({ type: "doubts", items, t: this.now(), seq: (last + Math.floor(last) + 1) / 2 });
    });
  };

  private setHand = (up: boolean): void => {
    this.dispatch({ type: "hand", up, at: this.now() });
    this.reply({ type: "hand", t: this.now(), up, position: up ? 2 : 0 });
  };

  private sayOnFloor = (text: string): void => {
    if (text.trim()) this.dispatch({ type: "floor_said", at: this.now() });
  };

  private react: AiClassController["react"] = (emoji) => {
    this.broadcast((envelope) => ({ ...envelope, type: "reactions", counts: { [emoji]: 3 } }));
  };

  private transcribe = async (): Promise<string> => {
    await new Promise<void>((resolve) => this.later(800, resolve));
    return PREVIEW_SPEECH;
  };

  private leave = (): void => {
    this.stop();
    this.show({ stage: "left" });
  };

  // ── outside the class ────────────────────────────────────────────────────

  private standAtTheDoor(door = this.settings.door): void {
    this.from = this.settings.from;
    const status = this.recording.http.status_before_the_doors_open.body;
    const place: ClassDoor = {
      state: door === "waiting" ? "not_open" : "open",
      opensAtMs: status.opens_at_ms, startsAtMs: this.recording.class.starts_at_ms, closesAtMs: status.closes_at_ms,
    };
    switch (door) {
      case "loading":
        this.show({ stage: "loading", connection: "idle" });
        return;
      case "waiting": {
        // Half an hour before the bell, doors ten minutes before it.
        const bell = this.recording.class.starts_at_ms;
        this.from = (bell - this.zeroMs) / 1000 - 1_800;
        this.startedAt = this.clock();
        this.show({ stage: "waiting", connection: "idle", door: { ...place, opensAtMs: bell - 600_000 } });
        return;
      }
      case "refused":
        this.show({
          stage: "refused", connection: "idle", refusal: { reason: "not_yours", message: "This class is not for you." },
        });
        return;
      case "error":
        this.show({ stage: "error", connection: "idle", problem: "unreachable" });
        return;
      case "missed":
        this.dispatch({ type: "over", reason: "missed", at: this.now() });
        this.show({ stage: "over", connection: "idle", reportStatus: "missing", door: { ...place, state: "missed" } });
        return;
      case "calledoff":
      case "moved":
      case "notgiven": {
        // Over without having been taught: called off, moved to another time, or it could not be given.
        const reason = door === "calledoff" ? "cancelled" : door === "moved" ? "rescheduled" : "credits";
        this.dispatch({ type: "over", reason, given: false, at: this.now() });
        this.show({ stage: "over", connection: "idle", reportStatus: "missing", door: { ...place, state: "ended" } });
        return;
      }
      default:
        this.show({ stage: "ready", connection: "idle", problem: null, door: place });
    }
  }

  // ── housekeeping ─────────────────────────────────────────────────────────

  private dispatch(action: ClassAction): boolean {
    const state = classReducer(this.shown.state, action);
    if (state === this.shown.state) return false;
    this.show({ state });
    return true;
  }

  private show(change: Partial<Shown>): void {
    const keys = Object.keys(change) as (keyof Shown)[];
    if (keys.every((k) => Object.is(this.shown[k], change[k]))) return;
    this.shown = { ...this.shown, ...change };
    this.controller = this.build();
    this.listeners.forEach((listener) => listener());
  }
}

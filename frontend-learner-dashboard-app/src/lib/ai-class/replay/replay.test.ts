import { describe, expect, it } from "vitest";

import type { QuizRound } from "../protocol";
import { ClassReplay, marked } from "./class-replay";
import type { ReplayMedia } from "./media";
import { chapterAt, endOf, mediaPlan, placeAt, type ReadyRecording, type RecordedEvent } from "./plan";

const T0 = 100_000;
const at = (s: number) => T0 + s * 1_000;
let seq = 10;
const say = (s: number, text: string, voice: string | null = null) =>
  ({ type: "say", t: at(s), seq: ++seq, text, index: 0, count: 1, concept_id: null, voice }) as RecordedEvent;
const control = (s: number, over: object) =>
  ({ type: "control", t: at(s), seq: ++seq, paused: false, ending: false, ...over }) as RecordedEvent;
const round = (s: number): QuizRound =>
  ({ round_id: "r1", kind: "mcq", prompt: "2 + 2?", options: ["3", "4"], index: 1, count: 1, graded: true,
    opens_at_ms: at(s), closes_at_ms: at(s + 20), time_limit_ms: 20_000 }) as unknown as QuizRound;
const progress = { topic_index: 0, topic_count: 1, topic_title: "Speed", done: 0, total: 2, percent: 0 };
const first = {
  type: "snapshot", t: at(0), server_ms: at(0), seq: 10, phase: "teaching", progress, starts_at_ms: at(0),
  class: { id: "c", title: "Speed", teacher_name: "Riya", language: "en" }, board: { topic_id: "t1", ops: [] }, caption: null,
  round: null, reveal: null, you: null, leaderboard: [], doubts: [], my_doubts: [], people: 3, hand: false, staff: false,
  paused: false, handover: false,
} as unknown as RecordedEvent;

const recording = (): ReadyRecording => ({
  state: "ready",
  class: { id: "c", title: "Speed", teacher_name: "Riya", teacher_avatar_file_id: null, language: "en", starts_at_ms: at(0), minutes: 5 },
  from_ms: at(0), to_ms: at(60), making: 0, chapters: [],
  voices: { v1: "https://files/v1.mp3" }, clips: [],
  events: [
    first,
    say(2, "Hello everyone", "v1"),
    { type: "quiz_open", t: at(10), seq: ++seq, ...round(10) } as RecordedEvent,
    { type: "quiz_close", t: at(30), seq: ++seq, round_id: "r1", void: false } as RecordedEvent,
    { type: "quiz_reveal", t: at(31), seq: ++seq, round_id: "r1", kind: "mcq", prompt: "2 + 2?", options: ["3", "4"], correct_index: 1,
      correct_text: "4", explanation: null, answered: 2, correct: 1, counts: [1, 1], fastest: [], graded: true } as unknown as RecordedEvent,
    say(50, "Well done"),
  ],
});

/** A stand-in for the browser's sound: it says when something is still loading. */
class FakeMedia implements ReplayMedia {
  ready = true;
  calls: { at: number; playing: boolean }[] = [];
  camera = null;
  screen = null;
  unlock = () => undefined;
  follow = (moment: number, playing: boolean) => (this.calls.push({ at: moment, playing }), this.ready);
  teacherSpeaking = () => false;
  shows = () => false;
  stop = () => undefined;
}

function player() {
  const media = new FakeMedia();
  let now = 0;
  const replay = new ClassReplay(recording(), media, "Amit", () => now);
  const tick = (replay as unknown as { tick(): void }).tick;
  return {
    media, replay,
    run(ms: number) {
      for (let t = 0; t < ms; t += 50) {
        now += 50;
        tick();
      }
    },
    state: () => replay.get().controller.state,
    clock: () => replay.get().clock,
  };
}

describe("what is heard when", () => {
  it("cuts the teacher's line where the next begins, or where somebody takes over", () => {
    const events = [say(0, "a".repeat(120), "v1"), say(3, "a".repeat(120), "v1"), control(5, { speaker: { identity: "u", name: "Ravi" } }), say(9, "no sound")];
    const plan = mediaPlan({
      events, voices: { v1: "u" },
      clips: [{ kind: "guest_voice", from_ms: at(8), to_ms: at(9), url: "g", mime: "" }, { kind: "guest_voice", from_ms: at(6), to_ms: at(7), url: "f", mime: "" }],
    });
    expect(plan.teacher.map((p) => [p.from, p.to])).toEqual([[at(0), at(3)], [at(3), at(5)]]);
    expect(plan.guest.map((p) => p.url)).toEqual(["f", "g"]);
  });

  it("finds the place and the chapter of a moment, and lets the last line finish", () => {
    const pieces = [1, 5, 9].map((from) => ({ from, to: from + 1, url: "" }));
    expect([0, 1, 6, 99].map((t) => placeAt(pieces, t))).toEqual([-1, 0, 1, 2]);
    const chapters = [1, 5].map((at_ms) => ({ at_ms, title: "", who: null }));
    expect([0, 1, 7].map((t) => chapterAt(chapters, t))).toEqual([-1, 0, 1]);
    expect(endOf({ events: [say(50, "a".repeat(240))], to_ms: at(51) })).toBe(at(70));
    expect(endOf({ events: [say(50, "a".repeat(240)), control(51, { ending: true })], to_ms: at(51) })).toBe(at(51));
  });
});

describe("a class watched again", () => {
  it("stands still until it is played, and then goes as it went", () => {
    const p = player();
    p.run(5_000);
    expect(p.clock()).toMatchObject({ at: at(0), playing: false });
    p.replay.play();
    p.run(3_000);
    expect(p.state().caption).toMatchObject({ text: "Hello everyone" });
    p.replay.setSpeed(2);
    p.run(4_000);
    expect(p.clock().at).toBe(at(11));
    expect(p.state().question?.round.round_id).toBe("r1");
    p.replay.pause();
    p.run(1_000);
    expect(p.clock()).toMatchObject({ at: at(11), playing: false });
    expect(p.media.calls.at(-1)).toMatchObject({ playing: false });
  });

  it("waits for a sound that is loading", () => {
    const p = player();
    p.replay.play();
    p.run(1_000);
    p.media.ready = false;
    p.run(3_000);
    expect(p.clock()).toMatchObject({ at: at(1), loading: true });
    p.media.ready = true;
    p.run(1_000);
    expect(p.clock()).toMatchObject({ at: at(2), loading: false });
  });

  it("goes ahead and back, and the class is as it was there", () => {
    const p = player();
    p.replay.seek(at(35));
    expect(p.state().reveal?.body.correct_index).toBe(1);
    p.replay.seek(at(12));
    expect(p.state().reveal).toBeNull();
    expect(p.state().question?.round.round_id).toBe("r1");
    p.replay.seek(at(-5));
    expect([p.clock().at, p.state().question]).toEqual([at(0), null]);
    p.replay.seek(at(999));
    expect(p.clock().over).toBe(true);
    p.replay.play();
    expect(p.clock()).toMatchObject({ at: at(0), playing: true, over: false });
  });

  it("lets whoever watches answer, marks it, and lets them try again after going back", async () => {
    const p = player();
    p.replay.seek(at(12));
    p.replay.get().controller.answer({ choice: 0 });
    p.replay.get().controller.answer({ choice: 1 }); // the first one counts
    expect(p.state().question?.answer).toMatchObject({ choice: 0 });
    p.replay.seek(at(35));
    expect(p.state().reveal?.result).toMatchObject({ answered: true, correct: false });
    p.replay.seek(at(5));
    p.replay.seek(at(12));
    expect(p.state().question?.answer.status).toBe("none");
    p.replay.get().controller.answer({ choice: 1 });
    p.replay.seek(at(35));
    expect(p.state().reveal?.result).toMatchObject({ correct: true });
  });

  it("stops by itself at the end", () => {
    const p = player();
    p.replay.seek(at(59));
    p.replay.play();
    p.run(3_000);
    expect(p.clock()).toMatchObject({ playing: false, over: true });
  });
});

it("marks only what can be marked without the teacher", () => {
  const typed = (text: string) => ({ choice: null, text, spoken: false });
  const numeric = { kind: "numeric", correct_index: null, correct_text: "1,000" } as never;
  expect([marked(typed("1000"), numeric), marked(typed("900"), numeric), marked(typed("many"), numeric)]).toEqual([true, false, null]);
  expect(marked(typed("force"), { kind: "short", correct_index: null, correct_text: "force" } as never)).toBeNull();
});

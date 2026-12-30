// @vitest-environment jsdom
import i18n from "i18next";
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { initReactI18next } from "react-i18next";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import { classReducer, initialClassState, type ClassState } from "@/lib/ai-class/class-state";
import { NO_ASSIST, NO_SPEAKER_VIEW, type AiClassController } from "@/lib/ai-class/controller";
import type { ClassEvent, SnapshotEvent } from "@/lib/ai-class/protocol";
import en from "@/locales/en/aiClass.json";

import { ClassStage } from "./ClassStage";
import { MeetScreen } from "./MeetScreen";

vi.mock("@/lib/auth/axiosInstance", () => ({ default: {} }));
vi.mock("@/components/tutor/TeacherAvatar", () => ({ TeacherAvatar: () => null, DefaultTeacherFace: () => <i data-face="" />, useTeacherPhotoUrl: () => null }));
vi.mock("@/components/tutor/Whiteboard", () => ({ Whiteboard: () => null }));

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

const snapshot = (over: Partial<SnapshotEvent>): SnapshotEvent => ({
  type: "snapshot", t: 5_000, server_ms: 5_000, seq: 10, phase: "teaching",
  progress: { topic_index: 0, topic_count: 1, topic_title: "Speed", done: 0, total: 2, percent: 0 },
  starts_at_ms: 1_000, class: { id: "c", title: "Speed", teacher_name: "Riya", language: "en" }, board: { topic_id: "t1", ops: [] },
  caption: null, round: null, reveal: null, you: { points: 0, streak: 0, rank: 1, of: 1, correct: 0, answered: 0 }, leaderboard: [], doubts: [],
  my_doubts: [], people: 12, hand: false, staff: false, paused: false, handover: false, ...over,
});
const stateOf = (over: Partial<SnapshotEvent>, ...events: object[]): ClassState =>
  events.reduce<ClassState>(
    (s, event) => classReducer(s, { type: "event", event: event as ClassEvent, at: 5_000 }),
    classReducer(initialClassState(), { type: "event", event: snapshot(over), at: 5_000 }),
  );
const round = (over: object) =>
  ({ round_id: "r1", kind: "mcq", prompt: "Which is a speed?", options: ["10 m", "10 m/s", "10 s"], number: 1, seconds: 20, opens_at_ms: 5_000, closes_at_ms: 25_000, your_choice: null, your_text: null, locked: false, ...over }) as never;

/** jsdom measures nothing: what is made smaller is told by its classes, and how it looks was looked at in a browser. */
describe("on a phone held sideways in a meeting", () => {
  let box: HTMLDivElement;
  let root: Root;
  const controller = (over: object) =>
    ({ stage: "in", connection: "connected", problem: null, details: null, door: null, meeting: null, voiceLeft: true, serverNow: () => 6_000, assist: NO_ASSIST, speakerView: NO_SPEAKER_VIEW, ...over }) as unknown as AiClassController;
  const stage = (s: ClassState, flat: boolean) =>
    act(() => root.render(<ClassStage key={String(flat)} controller={controller({ state: s, answer: () => undefined })} teacherName="Riya" camera={null} edgeToEdge flat={flat} />));
  const classes = (selector: string) => box.querySelector(selector)!.className.split(" ");

  beforeAll(async () => {
    await i18n.use(initReactI18next).init({ lng: "en", resources: { en: { aiClass: en } }, interpolation: { escapeValue: false } });
  });
  beforeEach(() => {
    box = document.body.appendChild(document.createElement("div"));
    root = createRoot(box);
  });
  afterEach(() => {
    act(() => root.unmount());
    box.remove();
    vi.unstubAllGlobals();
  });

  it("has every answer in view: two side by side, also of three", () => {
    const at = (flat: boolean) => {
      stage(stateOf({ phase: "quiz", round: round({}) }), flat);
      return { ring: classes('[role="timer"]'), rows: box.querySelector("button[aria-pressed]")!.parentElement!.className.split(" "), one: classes("button[aria-pressed]") };
    };
    const flat = at(true);
    expect(flat.ring).toContain("size-11");
    expect(flat.rows).toContain("grid-cols-2");
    expect(flat.one).toContain("min-h-11"); // still wide enough for a finger
    const usual = at(false);
    expect(usual.ring).not.toContain("size-11");
    expect(usual.rows).not.toContain("grid-cols-2");
    expect(usual.one).toContain("min-h-14");
  });

  it("lets the board be as low as the room is, so that its last line is in view", () => {
    for (const flat of [true, false]) {
      stage(stateOf({}), flat);
      expect(box.innerHTML.includes(".tutor-board]")).toBe(flat); // the board's own least height is lifted
    }
  });

  it("has the field to write in and the way to send it in view", () => {
    const field = (flat: boolean) => {
      stage(stateOf({ phase: "quiz", round: round({ kind: "open", options: [] }) }), flat);
      return classes("textarea");
    };
    expect(field(true)).toContain("min-h-11");
    expect(field(false)).toContain("min-h-24");
  });

  it("has the button to speak beside the words, for a learner whose turn it is", () => {
    const turn = (flat: boolean) => {
      stage(stateOf({}, { type: "floor_yours", t: 5_000, seconds: 30 }), flat);
      return classes(`[aria-label="${en.floor.mine}"]`);
    };
    expect(turn(true)).not.toContain("flex-col");
    expect(turn(false)).toContain("flex-col");
  });

  it("has how the question went and all answers in view together", () => {
    const asked = { phase: "quiz", round: round({ your_choice: 1, locked: true }) } as Partial<SnapshotEvent>;
    const how = (right: number, flat: boolean) => {
      const reveal = { type: "quiz_reveal", t: 6_000, seq: 11, round_id: "r1", kind: "mcq", answered: 3, people: 3, counts: [1, 1, 1], correct_index: right, correct_text: null, percent_correct: 33, fastest: null };
      const result = { type: "quiz_result", t: 6_000, round_id: "r1", answered: true, correct: right === 1, gained: right === 1 ? 100 : 0, hint: null, you: { points: 100, streak: 0, rank: 1, of: 3, correct: 1, answered: 1 } };
      stage(stateOf(asked, reveal, result), flat);
      const rows = [...box.querySelectorAll("li")];
      const said = (text: string) => [...box.querySelectorAll("li span, li p")].find((el) => el.childElementCount === 0 && el.textContent!.includes(text));
      return { list: rows[0]!.parentElement!.className.split(" "), rows, said };
    };
    // Which one is right the tick shows. That the wrong one is theirs is only told by words.
    const wrong = how(0, true);
    expect(wrong.list).toContain("grid-cols-2");
    expect(wrong.said(en.reveal.yours)!.className).not.toContain("sr-only");
    expect(wrong.rows[1]!.textContent).toContain(en.reveal.yours);
    expect(wrong.said(en.reveal.correct)!.className).toContain("sr-only");
    const right = how(1, true);
    expect(right.said(en.reveal.yours)!.className).toContain("sr-only");
    const usual = how(1, false);
    expect(usual.list).not.toContain("grid-cols-2");
    expect(usual.said(en.reveal.yours)!.className).not.toContain("sr-only");
    // In a narrow panel the points are below the words: side by side these had one on each line, and ran into the points.
    const words = [...box.querySelectorAll("p")].find((p) => p.textContent === en.reveal.right)!;
    expect(words.parentElement!.className.split(" ")).toEqual(expect.arrayContaining(["flex-col", "xs:flex-row", "xs:flex-wrap"]));
    expect(words.className.split(" ")).not.toContain("min-w-0");
    expect(words.nextElementSibling!.textContent).toBe("+100 points");
  });

  it("has the whole top of the class in view, and their own place", () => {
    const top = [1, 2, 3, 4, 5].map((rank) => ({ rank, name: `Pupil ${rank}`, points: 1_000 - rank, streak: 0 }));
    const you = { points: 10, streak: 0, rank: 9, of: 12, correct: 0, answered: 1, name: "Priya" };
    const list = (flat: boolean) => {
      stage(stateOf({ you } as Partial<SnapshotEvent>, { type: "leaderboard", t: 6_000, seq: 11, top, people: 12, show: true }), flat);
      return [...box.querySelectorAll("ol > li")];
    };
    const flat = list(true);
    expect(flat).toHaveLength(6); // three rows of two: nothing between them
    expect(flat[0]!.parentElement!.className.split(" ")).toEqual(expect.arrayContaining(["grid-rows-3", "grid-flow-col"]));
    expect(flat[5]!.textContent).toContain("Priya");
    expect(list(false)).toHaveLength(7); // a line above their own
  });

  it("has the class's first slide on the stage until it begins, as any teacher's would be", () => {
    const early = controller({ state: stateOf({ phase: "lobby", starts_at_ms: 126_000 }), details: { title: "Speed", teacherName: "Riya" } });
    const seen = (sheet: boolean) => {
      act(() => root.render(<ClassStage key={String(sheet)} controller={early} teacherName="Riya" camera={null} edgeToEdge sheet={sheet} />));
      return box.textContent;
    };
    const people = en.lobby.waiting_other.replace("{{count}}", "12");
    for (const text of ["Speed", "2:00"]) expect(seen(true)).toContain(text);
    expect(seen(true)).not.toContain(people); // a slide says nothing of who is there
    expect(seen(false)).toContain(people);
  });

  it("says when the class begins that she helps in, without the picture over it", () => {
    for (const strip of [true, false]) {
      vi.stubGlobal("matchMedia", (media: string) => ({ media, matches: strip && media.includes("340"), addEventListener: () => undefined, removeEventListener: () => undefined }));
      const early = controller({ stage: "waiting", state: initialClassState(), details: { title: "Speed", teacherName: "Riya", led: true }, door: { startsAtMs: 126_000 } });
      act(() => root.render(<MeetScreen key={String(strip)} controller={early} onNews={() => undefined} />));
      expect(box.textContent).toContain("2:00");
      expect(box.querySelector("svg") === null).toBe(strip);
    }
  });
});

// @vitest-environment jsdom
import i18n from "i18next";
import { act } from "react";
import { createRoot } from "react-dom/client";
import { renderToStaticMarkup } from "react-dom/server";
import { initReactI18next } from "react-i18next";
import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";

import { classReducer, initialClassState, type ClassState } from "@/lib/ai-class/class-state";
import { NO_ASSIST, NO_SPEAKER_VIEW, NO_TURN, type AiClassController, type ClassAssist } from "@/lib/ai-class/controller";
import type { ClassEvent, SnapshotEvent } from "@/lib/ai-class/protocol";
import en from "@/locales/en/aiClass.json";

import { MeetScreen, newsOf } from "./MeetScreen";

vi.mock("@/lib/auth/axiosInstance", () => ({ default: {} }));
vi.mock("@/components/tutor/TeacherAvatar", () => ({ TeacherAvatar: () => null }));
vi.mock("@/components/tutor/Whiteboard", () => ({ Whiteboard: () => <i data-board="" /> }));

const snapshot = (over: Partial<SnapshotEvent> = {}): SnapshotEvent => ({
  type: "snapshot", t: 5_000, server_ms: 5_000, seq: 10, phase: "teaching",
  progress: { topic_index: 0, topic_count: 1, topic_title: "Speed", done: 0, total: 2, percent: 0 },
  starts_at_ms: 1_000, class: { id: "c", title: "Speed", teacher_name: "Riya", language: "en" },
  board: { topic_id: "t1", ops: [] }, caption: null, round: null, reveal: null,
  you: { points: 0, streak: 0, rank: 1, of: 1, correct: 0, answered: 0 },
  leaderboard: [], doubts: [], my_doubts: [], people: 12, hand: false, staff: false, paused: false, handover: false, led: true, ...over,
});
const stateOf = (over: Partial<SnapshotEvent>, ...events: object[]): ClassState =>
  events.reduce<ClassState>(
    (s, event) => classReducer(s, { type: "event", event: event as ClassEvent, at: 6_000 }),
    classReducer(initialClassState(), { type: "event", event: snapshot(over), at: 5_000 }),
  );
const round = {
  round_id: "r1", kind: "mcq", prompt: "What is force?", options: ["m × a", "m ÷ a"], seconds: 20, opens_at_ms: 5_000, closes_at_ms: 25_000,
  your_choice: null, your_text: null, locked: false,
} as never;
const call = { what: "step", title: "Units", on: true } as const;
const staff = { staff: true, assistant: true, you: null };
const desk = {
  type: "desk", t: 6_000, doubts_open: 1, hands: [], hands_up: 0, people: 12, staff: 1, questions_waiting: 0, step: { can_jump: false },
  doubts: [{ id: "p1", text: "somebody hits me", by: "Bela", votes: 0, state: "held", spoken: false, care: true }],
};
const controller = (state: ClassState, over: Partial<AiClassController> = {}, assist: Partial<ClassAssist> = {}) =>
  ({
    stage: "in", connection: "connected", problem: null, refusal: null, role: state.assistant ? "assistant" : "learner", state, myName: "Asha",
    details: { title: "Speed", teacherName: "Riya", led: true, bare: false, camera: "off" }, door: null, meeting: { mic: false, sharing: false },
    seen: false, signal: "good", heard: true, soundBlocked: false, voiceLeft: true, teacherSpeaking: false, reportStatus: "none", summaryStatus: "none",
    summary: null, face: { status: "none", mount: () => undefined }, serverNow: () => 6_000,
    assist: { ...NO_ASSIST, ...assist }, speakerView: NO_SPEAKER_VIEW, ownTurn: NO_TURN,
    join: vi.fn(async () => undefined), retry: vi.fn(), openPrivate: vi.fn(), transcribe: vi.fn(), askDoubt: vi.fn(),
    ...over,
  }) as unknown as AiClassController;
const show = (c: AiClassController) => renderToStaticMarkup(<MeetScreen controller={c} onNews={() => undefined} />).replace(/&#x27;/g, "'");

describe("an AI class inside a meeting", () => {
  beforeAll(async () => {
    await i18n.use(initReactI18next).init({ lng: "en", resources: { en: { aiClass: en } }, interpolation: { escapeValue: false } });
  });

  it("gives a learner the way to ask beside a class a person teaches, and nothing the meeting has already", () => {
    const html = show(controller(stateOf({})));
    expect(html).toContain("Ask Riya");
    expect(html).toContain(en.doubts.placeholder);
    for (const never of [en.leave.action, en.camera.show, "data-board", en.assist.title, en.scores.title]) expect(html).not.toContain(never);
  });

  it("puts a question to the class on top of it, and the AI teacher when she is called", () => {
    expect(show(controller(stateOf({ round })))).toContain("What is force?");
    const called = show(controller(stateOf({ call, caption: "A newton is a unit." })));
    expect(called).toContain("A newton is a unit.");
    expect(called).toContain("data-board");
    expect(called).toContain("Ask Riya");
  });

  it("gives whoever teaches her help, without a second microphone, camera or screen", () => {
    const html = show(controller(stateOf(staff, desk)));
    for (const text of [en.assist.ask.open, en.assist.lead.askQuestions, en.assist.skip, en.meet.end]) expect(html).toContain(text);
    for (const never of [en.assist.speak.take, en.assist.speak.screenOn, en.assist.lead.speakTitle, en.assist.hands.title, en.assist.end.action, "Ask Riya"]) {
      expect(html).not.toContain(never);
    }
  });

  it("leaves out what needs a lesson when nothing was prepared", () => {
    const bare = { title: "Speed", teacherName: "Riya", led: true, bare: true, camera: "off" } as never;
    const html = show(controller(stateOf(staff, desk), { details: bare }));
    expect(html).toContain(en.assist.ask.open);
    expect(html).toContain(en.meet.idle);
    for (const never of [en.assist.skip, en.assist.repeat, en.assist.lead.askRest, en.assist.outline.title]) expect(html).not.toContain(never);
  });

  it("keeps a learner's private message shut while they share their screen in the meeting", () => {
    const shut = show(controller(stateOf(staff, desk), { meeting: { mic: true, sharing: true } }));
    expect(shut).toContain(en.assist.private.sharing);
    expect(shut).not.toContain("somebody hits me");
    expect(shut).not.toContain(en.notice.private);
    expect(show(controller(stateOf(staff, desk)))).toContain(en.notice.private);
  });

  it("gives the whole class screen where the AI teacher leads, and staff a way to take over", () => {
    const details = { title: "Speed", teacherName: "Riya", led: false, bare: false, camera: "off" } as never;
    const learner = show(controller(stateOf({ led: false }), { details }));
    expect(learner).toContain("data-board");
    expect(learner).not.toContain(en.leave.action);
    const teacher = { ...staff, led: false };
    // (On a narrow screen the panel is behind its button, so the line above the class is what is looked at.)
    expect(show(controller(stateOf(teacher, desk), { details }, { floor: "mine" }))).toContain(en.meet.waits);
  });

  it("tells the meeting when it needs this person, and when there is nothing to show", () => {
    expect(newsOf(controller(stateOf({})))).toEqual({ stage: "in", wanted: false, waiting: 0 });
    expect(newsOf(controller(stateOf({ round })))).toMatchObject({ wanted: true });
    expect(newsOf(controller(stateOf({ call })))).toMatchObject({ wanted: true });
    // Whoever teaches did it themselves; questions wait for them.
    expect(newsOf(controller(stateOf({ ...staff, round, call }, desk)))).toEqual({ stage: "in", wanted: false, waiting: 1 });
    const refused = (reason: string, role: string) => newsOf(controller(initialClassState(), { stage: "refused", refusal: { reason } as never, role: role as never }));
    expect(refused("off", "assistant").stage).toBe("off");
    expect(refused("no_lesson", "learner").stage).toBe("off");
    expect(refused("no_lesson", "assistant").stage).toBe("waiting");
    expect(newsOf(controller(initialClassState(), { stage: "refused", refusal: { reason: "not_found" } as never, role: null })).stage).toBe("off");
  });

  describe("coming in", () => {
    let undo: () => void = () => undefined;
    afterEach(() => {
      undo();
      vi.useRealTimers();
    });
    const mount = () => {
      vi.useFakeTimers();
      (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
      const root = createRoot(document.body.appendChild(document.createElement("div")));
      undo = () => act(() => root.unmount());
      const news = vi.fn();
      return { news, draw: (c: AiClassController) => act(() => root.render(<MeetScreen controller={c} onNews={news} />)) };
    };

    it("needs no tap, happens once, and is tried again by itself when it did not work", () => {
      const { draw, news } = mount();
      const [join, retry] = [vi.fn(async () => undefined), vi.fn()];
      const at = (over: Partial<AiClassController>) => controller(initialClassState(), { join, retry, ...over });
      draw(at({ stage: "loading" }));
      expect(join).not.toHaveBeenCalled();
      draw(at({ stage: "ready" }));
      draw(at({ stage: "ready" }));
      expect(join).toHaveBeenCalledTimes(1);
      draw(at({ stage: "joining" }));
      draw(at({ stage: "ready", problem: "unreachable" }));
      expect(document.body.textContent).toContain(en.error.title);
      act(() => void vi.advanceTimersByTime(9_000));
      expect(join).toHaveBeenCalledTimes(1);
      act(() => void vi.advanceTimersByTime(2_000));
      expect(join).toHaveBeenCalledTimes(2);
      expect(news.mock.calls.at(-1)).toEqual([{ stage: "loading", wanted: false, waiting: 0 }]);
    });
  });
});

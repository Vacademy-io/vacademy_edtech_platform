// @vitest-environment jsdom
import i18n from "i18next";
import { act } from "react";
import { createRoot } from "react-dom/client";
import { renderToStaticMarkup } from "react-dom/server";
import { initReactI18next } from "react-i18next";
import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";

import { classReducer, initialClassState, type ClassState } from "@/lib/ai-class/class-state";
import { NO_ASSIST, NO_SPEAKER_VIEW, NO_TURN, type AiClassController, type ClassAssist } from "@/lib/ai-class/controller";
import type { MeetingNews } from "@/lib/ai-class/meeting";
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
const MEETING = { mic: false, sharing: false, visible: true, main: false };
const HERS = { title: "Speed", teacherName: "Riya", led: false, bare: false, camera: "off" } as never;
const speaker = { identity: "u_1", name: "Meena", camera: false };
const controller = (state: ClassState, over: Partial<AiClassController> = {}, assist: Partial<ClassAssist> = {}) =>
  ({
    stage: "in", connection: "connected", problem: null, refusal: null, role: state.assistant ? "assistant" : "learner", state, myName: "Asha",
    details: { title: "Speed", teacherName: "Riya", led: true, bare: false, camera: "off" }, door: null, meeting: MEETING,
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
    const shut = show(controller(stateOf(staff, desk), { meeting: { ...MEETING, mic: true, sharing: true } }));
    expect(shut).toContain(en.assist.private.sharing);
    expect(shut).not.toContain("somebody hits me");
    expect(shut).not.toContain(en.notice.private);
    expect(show(controller(stateOf(staff, desk)))).toContain(en.notice.private);
  });

  it("gives the whole class screen where the AI teacher leads, and what a person needs beside the whiteboard when they take over", () => {
    const learner = show(controller(stateOf({ led: false }), { details: HERS }));
    expect(learner).toContain("data-board");
    expect(learner).not.toContain(en.leave.action);
    expect(learner).not.toContain(en.meet.micsOff);
    // Taken over for a while, or led from here on: the same for whoever teaches, and learners can still ask.
    const teacher = { ...staff, led: false };
    for (const over of [{ ...teacher, speaker }, { ...teacher, led: true }]) {
      const html = show(controller(stateOf(over as never, desk), { details: HERS }, { floor: "mine" }));
      expect(html).toContain(en.meet.helpsYou);
      expect(html).toContain(en.meet.micsOff);
      expect(html).not.toContain("data-board");
    }
    const beside = show(controller(stateOf({ led: false, speaker } as never), { details: HERS }));
    expect(beside).toContain("Ask Riya");
    expect(beside).not.toContain("data-board");
    expect(beside).not.toContain(en.meet.micsOff);
    // A class a person was to teach has the microphones as in any meeting.
    expect(show(controller(stateOf(staff, desk)))).not.toContain(en.meet.micsOff);
  });

  it("tells whoever runs it that she waits for a learner, and how to go on without one", () => {
    const nobody = { ...desk, people: 0, no_learner: true };
    const at = (over: object, details?: never) => show(controller(stateOf({ ...staff, ...over }, nobody), details ? { details } : {}));
    expect(at({ phase: "lobby" })).toContain(en.meet.startAloneLed);
    // On a narrow screen the panel is behind its button: the middle says it too, to whoever runs the class alone.
    expect(at({ phase: "lobby", led: false, waiting: true }, HERS)).toContain(en.meet.noLearner);
    expect(show(controller(stateOf({ phase: "lobby", led: false, waiting: true }), { details: HERS }))).not.toContain(en.meet.noLearner);
    expect(at({ phase: "teaching", led: false })).toContain(en.meet.goOn);
    expect(at({ phase: "teaching", led: true })).not.toContain(en.meet.goOn); // a person leads: nobody waits
    expect(show(controller(stateOf({ ...staff, led: false }, desk)))).not.toContain(en.meet.goOn);
  });

  it("shows no learner's name while whoever runs it shares their screen", () => {
    const roster = {
      type: "roster", t: 6_000, here: 1, left: 0,
      people: [{ identity: "u_7", name: "Bela Rao", here: true, now: null, hand: false, answered: 2, correct: 1, points: 100 }],
    };
    const at = (sharing: boolean) => show(controller(stateOf(staff, desk, roster), { meeting: { ...MEETING, sharing } }));
    expect(at(false)).toContain("Bela Rao");
    expect(at(true)).not.toContain("Bela Rao");
    expect(at(true)).toContain(en.meet.sharingNames);
  });

  describe("what it tells the meeting", () => {
    const place = { aside: false, been: true };
    const news = (c: AiClassController, over: Partial<typeof place> = {}) => newsOf(c, { ...place, ...over });

    it("is what needs a learner, each under a name of its own", () => {
      expect(news(controller(stateOf({})), { aside: true })).toEqual({ stage: "in", aside: true, wanted: null, waiting: 0 });
      expect(news(controller(stateOf({ round })))).toMatchObject({ wanted: "question r1" });
      expect(news(controller(stateOf({ round: { ...(round as object), round_id: "r2" } as never })))).toMatchObject({ wanted: "question r2" });
      expect(news(controller(stateOf({ call })))).toMatchObject({ wanted: "teacher" });
      // Given the rest of the lesson by the person who leads: she speaks to the class.
      expect(news(controller(stateOf({ led: false })))).toMatchObject({ wanted: "teacher" });
      // Where the class is hers she always does: nothing new.
      expect(news(controller(stateOf({ led: false }), { details: HERS }))).toMatchObject({ wanted: null });
    });

    it("is, for whoever teaches, nothing they did themselves: only what they need to give the class back, and how it went", () => {
      expect(news(controller(stateOf({ ...staff, round, call }, desk)))).toEqual({ stage: "in", aside: false, wanted: null, waiting: 1 });
      const teacher = { ...staff, led: false };
      expect(news(controller(stateOf(teacher), { details: HERS }))).toMatchObject({ wanted: null });
      expect(news(controller(stateOf({ ...teacher, speaker } as never), { details: HERS }))).toMatchObject({ wanted: "class" });
      expect(news(controller(stateOf({ ...teacher, led: true }), { details: HERS }))).toMatchObject({ wanted: "class" });
      const over = (role: string, details: never | undefined, been: boolean) =>
        news(controller(initialClassState(), { stage: "over", role: role as never, ...(details ? { details } : {}) }), { been });
      expect(over("assistant", HERS, true)).toMatchObject({ stage: "over", wanted: "report" });
      expect(over("assistant", HERS, false)).toMatchObject({ wanted: null }); // came when it was over already
      expect(over("assistant", undefined, true)).toMatchObject({ wanted: null }); // the meeting is their class, and goes on
      expect(over("learner", HERS, true)).toMatchObject({ wanted: null });
    });

    it("is nothing yet while it does not know who has the class", () => {
      const early = controller(initialClassState(), { details: HERS });
      expect(news(early)).toMatchObject({ stage: "loading", wanted: null });
      expect(news(controller({ ...initialClassState(), oneMoment: true }, { details: HERS }))).toMatchObject({ stage: "in" });
    });

    it("is that there is nothing to show, for all but the staff who can do something about it", () => {
      const refused = (reason: string, role: string | null) =>
        news(controller(initialClassState(), { stage: "refused", refusal: { reason } as never, role: role as never }));
      expect(refused("off", "assistant").stage).toBe("off");
      expect(refused("no_lesson", "learner")).toMatchObject({ stage: "off", wanted: null });
      expect(refused("no_lesson", "assistant")).toMatchObject({ stage: "waiting", wanted: "notice" });
      expect(refused("credits", "staff")).toMatchObject({ stage: "waiting", wanted: "notice" });
      expect(refused("not_found", null).stage).toBe("off");
    });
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
      expect(news.mock.calls.at(-1)).toEqual([{ stage: "loading", aside: true, wanted: null, waiting: 0 }]);
    });

    it("keeps what it said on the page while it asks again behind it", () => {
      const { draw, news } = mount();
      const at = (over: Partial<AiClassController>) => controller(initialClassState(), { role: "assistant", details: HERS, ...over });
      draw(at({ stage: "refused", refusal: { reason: "credits" } as never }));
      for (const over of [{ stage: "loading" }, { stage: "ready" }, { stage: "joining" }] as Partial<AiClassController>[]) {
        draw(at(over));
        expect(document.body.textContent).toContain(en.meet.credits);
      }
      expect(news.mock.calls).toEqual([[{ stage: "waiting", aside: true, wanted: "notice", waiting: 0 }]]);
      // She can come now.
      draw(at({ stage: "in", state: stateOf({ ...staff, led: false }) }));
      expect(document.body.textContent).not.toContain(en.meet.credits);
      expect(news.mock.calls.at(-1)).toEqual([{ stage: "in", aside: false, wanted: null, waiting: 0 }]);
    });
  });

  describe("its place in the meeting, in a class the AI teacher gives", () => {
    let undo: () => void = () => undefined;
    afterEach(() => {
      undo();
      vi.useRealTimers();
    });
    const MAIN = { ...MEETING, main: true };
    const mount = (loadReplay?: () => Promise<never>) => {
      vi.useFakeTimers();
      (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
      const root = createRoot(document.body.appendChild(document.createElement("div")));
      undo = () => act(() => root.unmount());
      const news = vi.fn();
      const draw = (state: ClassState, over: Partial<AiClassController> = {}, assist: Partial<ClassAssist> = {}) =>
        act(() => root.render(
          <MeetScreen controller={controller(state, { details: HERS, meeting: MAIN, ...over }, assist)} onNews={news} loadReplay={loadReplay} />,
        ));
      return { draw, told: () => news.mock.calls.at(-1)?.[0] as MeetingNews };
    };
    const page = () => document.body.textContent ?? "";
    const button = (label: string) => [...document.querySelectorAll("button")].find((b) => b.textContent?.trim() === label);
    const press = (label: string) => act(() => button(label)!.click());
    const wait = (ms: number) => {
      for (let at = 0; at < ms; at += 1_000) act(() => void vi.advanceTimersByTime(1_000));
    };
    const hers = stateOf({ led: false });
    const theirs = stateOf({ led: false, speaker } as never);
    const over = (reason: string, ...events: object[]) =>
      classReducer(stateOf({ led: false }, ...events), { type: "over", reason, given: true, at: 9_000 } as never);

    it("is the middle while she teaches, and the side as long as a person has the class", () => {
      const { draw, told } = mount();
      draw(initialClassState(), { stage: "waiting" });
      expect(told()).toMatchObject({ stage: "waiting", aside: false });
      draw(hers);
      expect(told()).toMatchObject({ stage: "in", aside: false });
      draw(theirs);
      expect(told()).toMatchObject({ aside: true });
      draw(stateOf({ led: true }));
      expect(told()).toMatchObject({ aside: true });
      draw(hers);
      expect(told()).toMatchObject({ aside: false });
    });

    it("is not the middle at all for somebody who comes while a person has the class", () => {
      const { draw, told } = mount();
      draw(initialClassState());
      expect(told()).toMatchObject({ stage: "loading" });
      draw(theirs);
      expect(told()).toMatchObject({ stage: "in", aside: true });
    });

    it("stays where it is while she is sent away, or while her class goes to another server", () => {
      const passing = (from: object, over: object) =>
        stateOf({ led: false, ...from } as never, { type: "control", t: 6_500, seq: 11, paused: false, ending: false, speaker: null, led: false, ...over });
      for (const who of [{}, staff]) {
        for (const over of [{ ending: true }, { handover: true }]) {
          const { draw, told } = mount();
          // A person teaches on the whiteboard.
          draw(stateOf({ led: false, ...who, speaker } as never));
          expect(told()).toMatchObject({ stage: "in", aside: true });
          draw(passing({ ...who, speaker }, over));
          expect(told()).toMatchObject({ stage: "in", aside: true });
          undo();
          // She teaches.
          const hersNow = mount();
          hersNow.draw(stateOf({ led: false, ...who }));
          hersNow.draw(passing(who, over));
          expect(hersNow.told()).toMatchObject({ stage: "in", aside: false });
          undo();
        }
      }
      const { draw, told } = mount();
      draw(theirs);
      draw(passing({ speaker }, { ending: true }));
      // Its last word may come before the room is closed: nobody has the class any more, and it is over.
      draw(stateOf({ led: false, speaker } as never, { type: "ended", t: 6_600, seq: 11, reason: "ended_by_staff", podium: [] }));
      expect(told()).toMatchObject({ stage: "in", aside: true });
      draw(over("ended_by_staff"), { stage: "over" });
      expect(told()).toMatchObject({ stage: "over", aside: true });
      expect(page()).not.toContain(en.meet.goesOn);
    });

    it("goes out of the way once it is cut off for good, says so, and is back as the class is", () => {
      const { draw, told } = mount();
      const retry = vi.fn();
      draw(hers);
      draw(hers, { connection: "reconnecting" });
      expect(told()).toMatchObject({ aside: false });
      draw(hers, { connection: "lost", problem: "lost", retry });
      expect(told()).toEqual({ stage: "in", aside: true, wanted: "line", waiting: 0 });
      expect(page()).toContain(en.notice.lost);
      press(en.retry);
      expect(retry).toHaveBeenCalledTimes(1);
      // In the room again, but the class has not said how it stands: a person may have it by now.
      draw(hers, { connection: "reconnecting" });
      draw(classReducer(hers, { type: "connected", at: 8_000 }));
      expect(told()).toMatchObject({ aside: true, wanted: null });
      draw(hers);
      expect(told()).toMatchObject({ aside: false });
      // With a person teaching there is nothing they miss at once.
      draw(theirs, { connection: "lost", problem: "lost" });
      expect(told()).toMatchObject({ aside: true, wanted: null });
    });

    it("says so to somebody whose line never came about, with a way to try again", () => {
      const led = { ...(HERS as object), led: true } as never;
      for (const details of [HERS, led]) {
        const { draw, told } = mount();
        const retry = vi.fn();
        const at = (connection: string) => draw(initialClassState(), { details, connection: connection as never, problem: connection === "lost" ? "lost" : null, retry });
        at("connecting");
        expect(told()).toMatchObject({ stage: "loading" });
        expect(page()).not.toContain(en.notice.lost);
        at("lost");
        expect(told()).toEqual({ stage: "in", aside: true, wanted: details === HERS ? "line" : null, waiting: 0 });
        expect(page()).toContain(en.notice.lost);
        press(en.retry);
        expect(retry).toHaveBeenCalledTimes(1);
        at("reconnecting");
        expect(told()).toMatchObject({ stage: "loading", aside: true });
        undo();
      }
    });

    it("keeps the time until the class in the middle, also for somebody who was refused before", () => {
      const { draw, told } = mount();
      draw(initialClassState(), { stage: "refused", refusal: { reason: "no_lesson" } as never, role: "assistant" });
      expect(told()).toMatchObject({ aside: true });
      draw(initialClassState(), { stage: "waiting" });
      expect(told()).toMatchObject({ stage: "waiting", aside: false });
    });

    it("counts nothing as read while it is behind a closed panel", () => {
      const { draw } = mount();
      const readAnswer = vi.fn();
      const answered = { type: "my_doubt", t: 6_500, id: "d1", text: "Why?", state: "answered", mine: true, answer: "Because.", by: "ai" };
      const state = stateOf({ led: true }, answered);
      draw(state, { readAnswer, meeting: { ...MEETING, visible: false } });
      expect(page()).toContain("Because.");
      expect(readAnswer).not.toHaveBeenCalled();
      draw(state, { readAnswer, meeting: MEETING });
      expect(readAnswer).toHaveBeenCalledWith("d1");
    });

    it("loses nothing of what somebody is writing when it goes to the side and back", () => {
      const { draw } = mount();
      draw(theirs);
      const box = () => document.querySelector<HTMLTextAreaElement>(`textarea[placeholder="${en.doubts.placeholder}"]`)!;
      act(() => {
        Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, "value")!.set!.call(box(), "Why is force");
        box().dispatchEvent(new Event("input", { bubbles: true }));
      });
      draw(hers);
      draw(theirs);
      expect(box().value).toBe("Why is force");
    });

    it("goes on with learners' questions while whoever runs it shares their screen, without saying whose they are", () => {
      const of = (id: string, text: string, over: object = {}) =>
        ({ id, text, by: "Bela Rao (Learner 3)", votes: 0, state: "shown", spoken: false, to: 1, ...over });
      const list = { ...desk, doubts: [
        of("d1", "What is force?"), of("d2", "You are a bad teacher", { state: "held" }), of("d3", "Is she real?", { state: "waiting" }),
        of("d4", "Why does ice float?", { state: "held", draft: "It is lighter than water." }),
      ], hands: [{ identity: "u_7", name: "Bela Rao" }], hands_up: 1 };
      const answers = {
        type: "answers", t: 6_000, mode: "auto", able: true, n: 1, unheard: false, chat: { n: 0, items: [] },
        items: [{ id: "d9", text: "What is mass?", by: "Bela Rao", to: 1, answer: "How much matter.", who: "ai", name: null, part: null, corrected: false }],
      };
      const known = [{ id: "d1", text: "What is force?", by: "Learner 3", votes: 0, spoken: false, answered: false }];
      const { draw } = mount();
      const at = (sharing: boolean, over: Partial<SnapshotEvent> = {}, details?: never) =>
        draw(stateOf({ ...staff, doubts: known, ...over }, list, answers), { meeting: { ...MEETING, sharing }, ...(details ? { details } : {}) });
      at(false);
      press(en.assist.doubts.written.replace("{{n}}", "1"));
      press(en.doubts.own.all.replace("{{n}}", "4"));
      for (const text of ["Bela Rao (Learner 3) asked", "You are a bad teacher", "Is she real?", "Bela Rao asked"]) expect(page()).toContain(text);
      at(true);
      for (const never of ["Bela", "You are a bad teacher", "Is she real?"]) expect(page()).not.toContain(never);
      // What there is to do goes on: with the name the class knows, or none.
      for (const text of ["What is force?", "Learner 3 asked", "Why does ice float?", "It is lighter than water.", "What is mass?", en.assist.private.sharing]) {
        expect(page()).toContain(text);
      }
      at(true, { led: false, speaker } as never, HERS);
      expect(page()).toContain("Raised hands (1)");
      expect(page()).not.toContain("Bela");
    });

    it("gives a learner the way back to the whiteboard once she is done, which comes by itself", () => {
      const { draw, told } = mount();
      draw(hers);
      draw(over("completed"), { stage: "over" });
      expect(told()).toEqual({ stage: "over", aside: false, wanted: null, waiting: 0 });
      expect(page()).toContain(en.meet.goesOn);
      expect(page()).toContain("closes in 1:00");
      wait(59_000);
      expect(told()).toMatchObject({ aside: false });
      wait(2_000);
      expect(told()).toMatchObject({ stage: "over", aside: true });
      expect(page()).not.toContain(en.meet.goesOn);
      expect(page()).toContain(en.meet.over); // the report is still there, at the side
    });

    it("is sooner back when she was sent away, and stays for whoever wants to stay", () => {
      const { draw, told } = mount();
      draw(hers);
      draw(over("ended_by_staff"), { stage: "over" });
      expect(page()).toContain("closes in 0:15");
      press(en.meet.stay);
      wait(120_000);
      expect(told()).toMatchObject({ aside: false });
      expect(page()).not.toContain("closes in");
      press(en.meet.back);
      expect(told()).toMatchObject({ aside: true });
    });

    it("counts from what it learns a moment after the end", () => {
      const { draw, told } = mount();
      draw(hers);
      draw(stateOf({ led: false, phase: "ended" } as never), { stage: "over" });
      expect(page()).toContain("closes in 1:00");
      wait(1_000);
      draw(over("ended_by_staff"), { stage: "over" });
      expect(page()).toContain("closes in 0:14");
      wait(15_000);
      expect(told()).toMatchObject({ aside: true });
    });

    it("does not go away by itself while something private is open, or once they have looked at the class again", () => {
      const care = { type: "my_doubt", t: 6_500, id: "d1", text: "", state: "care", say: "Call 112." };
      const first = mount();
      first.draw(hers);
      first.draw(over("ended_by_staff", care), { stage: "over" });
      wait(60_000);
      expect(first.told()).toMatchObject({ aside: false });
      expect(page()).toContain(en.doubts.private.title);
      expect(button(en.meet.back)).toBeDefined();
      undo();

      const second = mount(() => new Promise(() => undefined));
      second.draw(hers);
      const recorded = { ...(HERS as object), recorded: true } as never;
      second.draw(over("ended_by_staff"), { stage: "over", details: recorded });
      press(en.replay.open);
      wait(60_000);
      expect(second.told()).toMatchObject({ aside: false });
    });

    it("gives staff the whiteboard at once, with the report and the word on microphones at the side", () => {
      const { draw, told } = mount();
      const teacher = { ...staff, led: false };
      draw(stateOf(teacher), {}, {});
      expect(told()).toMatchObject({ aside: false });
      const done = classReducer(stateOf(teacher), { type: "over", reason: "completed", given: true, at: 9_000 } as never);
      draw(done, { stage: "over", role: "assistant" });
      expect(told()).toEqual({ stage: "over", aside: true, wanted: "report", waiting: 0 });
      expect(page()).toContain(en.meet.micsOff);
      expect(page()).not.toContain(en.meet.goesOn);
      expect(page()).not.toContain("Lock viewers");
      press(en.meet.micsHow);
      expect(page()).toContain("Lock viewers");
    });

    it("opens nothing for somebody who comes when it is over already", () => {
      const { draw, told } = mount();
      draw(over("completed"), { stage: "over" });
      expect(told()).toEqual({ stage: "over", aside: true, wanted: null, waiting: 0 });
      expect(page()).not.toContain(en.meet.goesOn);
    });

    it("has no way back to offer where the meeting put it at the side anyway", () => {
      const { draw } = mount();
      draw(hers, { meeting: MEETING });
      draw(over("completed"), { stage: "over", meeting: MEETING });
      expect(page()).not.toContain(en.meet.goesOn);
    });
  });
});

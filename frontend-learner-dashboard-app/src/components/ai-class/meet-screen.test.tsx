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
vi.mock("@/components/tutor/TeacherAvatar", () => ({ TeacherAvatar: () => null, DefaultTeacherFace: () => <i data-face="" />, useTeacherPhotoUrl: () => null }));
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
const MEETING = { mic: false, sharing: false, visible: true, main: false, lent: false, closable: false, hand: null, backdrop: null };
const HERS = { title: "Speed", teacherName: "Riya", led: false, bare: false, camera: "off" } as never;
const LED = { ...(HERS as object), led: true } as never;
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
    // Her name has the one sign of what she is; whoever runs the class knows it.
    const name = (page: string) => new DOMParser().parseFromString(page, "text/html").querySelector("h1")?.textContent;
    expect(name(html)).toContain(`Riya${en.meet.ai}`);
    expect(name(show(controller(stateOf(staff, desk))))).toBe("Riya");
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
    for (const text of [en.meet.askClass, en.assist.lead.askQuestions, en.meet.end]) expect(html).toContain(text);
    for (const never of [en.assist.speak.take, en.assist.speak.screenOn, en.assist.lead.speakTitle, en.assist.hands.title, en.assist.end.action, "Ask Riya"]) {
      expect(html).not.toContain(never);
    }
    // The panel is narrow: asking the class comes before learners' questions, and skipping shows only while she explains something.
    expect(html.indexOf(en.meet.askClass)).toBeLessThan(html.indexOf(en.assist.doubts.title));
    expect(html).not.toContain(en.assist.skip);
    expect(show(controller(stateOf(staff, { ...desk, step: { can_jump: true } })))).toContain(en.assist.skip);
  });

  it("leaves out what needs a lesson when nothing was prepared", () => {
    const bare = { title: "Speed", teacherName: "Riya", led: true, bare: true, camera: "off" } as never;
    const html = show(controller(stateOf(staff, desk), { details: bare }));
    expect(html).toContain(en.meet.askClass);
    expect(html).toContain(en.meet.idle);
    for (const never of [en.assist.skip, en.assist.repeat, en.assist.lead.askRest, en.assist.outline.title]) expect(html).not.toContain(never);
    // Nor is it said there that she answers from one.
    const unheard = stateOf(staff, desk, { type: "answers", t: 6_000, mode: "auto", able: true, n: 0, drafts: 0, unheard: true, items: [], chat: { n: 0, items: [] } });
    expect(show(controller(unheard, { details: bare }))).toContain(en.meet.noLesson);
    expect(show(controller(unheard, { details: bare }))).not.toContain(en.assist.answers.unheard);
    expect(show(controller(unheard))).toContain(en.assist.answers.unheard);
    expect(show(controller(unheard))).not.toContain(en.meet.noLesson);
  });

  it("keeps a learner's private message shut while they share their screen in the meeting", () => {
    const shut = show(controller(stateOf(staff, desk), { meeting: { ...MEETING, mic: true, sharing: true } }));
    expect(shut).toContain(en.assist.private.sharing);
    expect(shut).not.toContain("somebody hits me");
    expect(shut).not.toContain(en.notice.private);
    expect(show(controller(stateOf(staff, desk)))).toContain(en.notice.private);
  });

  it("shows a learner her class the way a meeting shows any teacher's", () => {
    // What is there to be seen: not what is only read aloud.
    const seen = (c: AiClassController) => {
      const page = document.createElement("div");
      page.innerHTML = show(c);
      page.querySelectorAll(".sr-only").forEach((hidden) => hidden.remove());
      return page;
    };
    const taught = stateOf({ led: false, caption: "Force is a push.", leaderboard: [{ rank: 1, name: "Bela", points: 100, streak: 0 }] } as never);
    const page = seen(controller(taught, { details: HERS }));
    expect(page.querySelector("[data-face]")).not.toBeNull();
    expect(page.querySelector("[data-board]")).not.toBeNull();
    const chip = [...page.querySelectorAll("span")].find((e) => e.textContent === `Riya${en.meet.ai}`);
    expect(chip).toBeDefined(); // her name, with the one sign of what she is
    for (const text of ["Force is a push.", en.bar.ask, en.bar.scores]) expect(page.textContent).toContain(text);
    // The meeting has its own title, reactions and way out; and nothing else says that she is another kind of teacher.
    for (const never of ["AI teacher", "Speed", "12", en.boardEmpty.replace("{{name}}", "Riya")]) expect(page.textContent).not.toContain(never);
    for (const never of [`[aria-label="${en.reactions.title}"]`, '[role="progressbar"]', "header", "nav"]) expect(page.querySelector(never)).toBeNull();
    // Staff keep what they run it with.
    expect(seen(controller(stateOf({ ...staff, led: false }, desk), { details: HERS })).querySelector('[role="progressbar"]')).not.toBeNull();
  });

  it("has the colour of the meeting around her class, and only there", () => {
    const backdrop = "rgb(6, 23, 42)";
    const colour = (state: ClassState, over: Partial<AiClassController> = {}) => {
      const page = document.createElement("div");
      page.innerHTML = show(controller(state, { details: HERS, meeting: { ...MEETING, main: true, backdrop }, ...over }));
      return (page.firstElementChild as HTMLElement).style.backgroundColor;
    };
    const hers = stateOf({ led: false });
    expect(colour(hers)).toBe(backdrop);
    expect(colour(initialClassState(), { stage: "waiting" })).toBe(backdrop);
    expect(colour(hers, { meeting: { ...MEETING, main: true } })).toBe("");
    for (const [state, over] of [
      [stateOf({ ...staff, led: false }), {}], [stateOf({}), { details: undefined }], [stateOf({ led: false, speaker } as never), {}],
      [initialClassState(), { stage: "over" }], [initialClassState(), { stage: "ready", problem: "unreachable" }],
    ] as [ClassState, Partial<AiClassController>][]) {
      expect(colour(state, over)).toBe("");
    }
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
    // Beside a class a person teaches the list is folded until it is asked for. (Opened, it names nobody while they share: see the panel's own tests.)
    for (const sharing of [false, true]) {
      expect(at(sharing)).toContain(en.assist.roster.title);
      expect(at(sharing)).not.toContain("Bela Rao");
    }
  });

  describe("what it tells the meeting", () => {
    const place = { aside: false, been: true, staged: false, stood: false, away: false };
    const news = (c: AiClassController, over: Partial<typeof place> = {}) => newsOf(c, { ...place, ...over });

    it("is what needs a learner, each under a name of its own", () => {
      expect(news(controller(stateOf({})), { aside: true })).toEqual({ stage: "in", aside: true, staged: false, wanted: null, waiting: 0 });
      expect(news(controller(stateOf({ round })))).toMatchObject({ wanted: "question r1" });
      expect(news(controller(stateOf({ round: { ...(round as object), round_id: "r2" } as never })))).toMatchObject({ wanted: "question r2" });
      expect(news(controller(stateOf({ call })))).toMatchObject({ wanted: "teacher" });
      // Given the rest of the lesson by the person who leads: she speaks to the class.
      expect(news(controller(stateOf({ led: false })))).toMatchObject({ wanted: "teacher" });
      // Where the class is hers she always does: nothing new.
      expect(news(controller(stateOf({ led: false }), { details: HERS }))).toMatchObject({ wanted: null });
    });

    it("is her, beside a person's class, only while she has the word and can be reached", () => {
      // The person who teaches took the word from her: the whiteboard is theirs, and her page is not needed.
      expect(news(controller(stateOf({ led: false, speaker } as never)))).toMatchObject({ wanted: null });
      expect(news(controller(stateOf({ call, speaker } as never)))).toMatchObject({ wanted: null });
      // (A class of her own that somebody leads for a while: as it was.)
      expect(news(controller(stateOf({ call, speaker } as never), { details: HERS }))).toMatchObject({ wanted: "teacher" });
      // Her server is away for longer than a moment: there is nothing of hers to look at, and whoever teaches gets
      // their panel, which says so.
      expect(news(controller(stateOf({ led: false })), { away: true })).toMatchObject({ wanted: null });
      expect(news(controller(stateOf({ ...staff, led: false }, desk)), { stood: true, away: true })).toMatchObject({ wanted: "class" });
      expect(news(controller(stateOf({ ...staff, led: false }, desk)), { stood: true })).toMatchObject({ wanted: null });
      // Cut off from her while she speaks to the class: they are told, staff too. Not while the person teaches.
      expect(news(controller(stateOf({ call }), { connection: "lost" }))).toMatchObject({ wanted: "line" });
      expect(news(controller(stateOf({ led: false }), { connection: "lost" }))).toMatchObject({ wanted: "line" });
      expect(news(controller(stateOf({ ...staff, call }, desk), { connection: "lost" }))).toMatchObject({ wanted: "line" });
      expect(news(controller(stateOf({}), { connection: "lost" }))).toMatchObject({ wanted: null });
      expect(news(controller(stateOf({ led: false, speaker } as never), { connection: "lost" }))).toMatchObject({ wanted: null });
    });

    it("is, for whoever teaches, nothing they did themselves: only what they need to give the class back, and how it went", () => {
      expect(news(controller(stateOf({ ...staff, round, call }, desk)))).toEqual({ stage: "in", aside: false, staged: false, wanted: null, waiting: 1 });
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
      expect(news.mock.calls.at(-1)).toEqual([{ stage: "loading", aside: true, staged: false, wanted: null, waiting: 0, done: false }]);
    });

    it("keeps what it said on the page while it asks again behind it", () => {
      const { draw, news } = mount();
      const at = (over: Partial<AiClassController>) => controller(initialClassState(), { role: "assistant", details: HERS, ...over });
      draw(at({ stage: "refused", refusal: { reason: "credits" } as never }));
      for (const over of [{ stage: "loading" }, { stage: "ready" }, { stage: "joining" }] as Partial<AiClassController>[]) {
        draw(at(over));
        expect(document.body.textContent).toContain(en.meet.credits);
      }
      expect(news.mock.calls).toEqual([[{ stage: "waiting", aside: true, staged: false, wanted: "notice", waiting: 0, done: false }]]);
      // She can come now.
      draw(at({ stage: "in", state: stateOf({ ...staff, led: false }) }));
      expect(document.body.textContent).not.toContain(en.meet.credits);
      expect(news.mock.calls.at(-1)).toEqual([{ stage: "in", aside: false, staged: false, wanted: null, waiting: 0, done: false }]);
    });
  });

  describe("its place in the meeting, in a class the AI teacher gives", () => {
    let undo: () => void = () => undefined;
    afterEach(() => {
      undo();
      vi.useRealTimers();
      vi.unstubAllGlobals();
    });
    const MAIN = { ...MEETING, main: true };
    const mount = (loadReplay?: () => Promise<never>, lower?: () => void) => {
      vi.useFakeTimers();
      (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
      const root = createRoot(document.body.appendChild(document.createElement("div")));
      undo = () => act(() => root.unmount());
      const [news, close] = [vi.fn(), vi.fn()];
      const draw = (state: ClassState, over: Partial<AiClassController> = {}, assist: Partial<ClassAssist> = {}) =>
        act(() => root.render(
          <MeetScreen
            controller={controller(state, { details: HERS, meeting: MAIN, ...over }, assist)}
            onNews={news} onClose={close} onLowerHand={lower} loadReplay={loadReplay}
          />,
        ));
      return { draw, close, told: () => news.mock.calls.at(-1)?.[0] as MeetingNews };
    };
    const page = () => document.body.textContent ?? "";
    const button = (label: string) => [...document.querySelectorAll("button")].find((b) => b.textContent?.trim() === label);
    const press = (label: string) => act(() => button(label)!.click());
    const wait = (ms: number) => {
      for (let at = 0; at < ms; at += 1_000) act(() => void vi.advanceTimersByTime(1_000));
    };
    const type = (field: HTMLInputElement | HTMLTextAreaElement, text: string) =>
      act(() => {
        const kind = field instanceof HTMLTextAreaElement ? HTMLTextAreaElement : HTMLInputElement;
        Object.getOwnPropertyDescriptor(kind.prototype, "value")!.set!.call(field, text);
        field.dispatchEvent(new Event("input", { bubbles: true }));
      });
    const hers = stateOf({ led: false });
    const theirs = stateOf({ led: false, speaker } as never);

    it("beside a class a person teaches, asks for the middle while she is called, and is her panel until the meeting gives it", () => {
      const { draw, told } = mount();
      const SIDE = { ...MEETING, main: false };
      const called = stateOf({ call, caption: "A newton is a unit." });
      draw(stateOf({}), { details: LED, meeting: SIDE });
      expect(told()).toMatchObject({ aside: true, staged: false, wanted: null });
      // Called: she asks for the middle. Until the meeting has put her there this is her panel still (a shared screen
      // keeps her at the side, and so does a meeting that cannot move her).
      draw(called, { details: LED, meeting: SIDE });
      expect(told()).toMatchObject({ aside: false, staged: true, wanted: "teacher" });
      expect(page()).toContain(en.meet.helper);
      // There: the class as she gives it, without a hand to raise for her: hands are the teacher's in their class.
      draw(called, { details: LED, meeting: MAIN });
      expect(page()).not.toContain(en.meet.helper);
      expect(page()).toContain("A newton is a unit.");
      expect(page()).not.toContain(en.hand.short);
      // Somebody takes the word from her: the whiteboard is theirs at once.
      draw(stateOf({ call, speaker } as never), { details: LED, meeting: MAIN });
      expect(told()).toMatchObject({ aside: true, staged: false });
      // Done: back to the side, and the page is her panel again before the meeting has moved it.
      draw(stateOf({}), { details: LED, meeting: MAIN });
      expect(told()).toMatchObject({ aside: true, staged: false, wanted: null });
      expect(page()).toContain(en.meet.helper);
      // Given the rest of the lesson she has the middle to its end.
      draw(stateOf({ led: false }), { details: LED, meeting: MAIN });
      expect(told()).toMatchObject({ aside: false, staged: true });
    });

    it("gives whoever teaches their panel back each time she is done, and not before she was ever called", () => {
      const { draw, told } = mount();
      draw(stateOf(staff, desk), { details: LED, meeting: { ...MEETING, main: false } });
      expect(told()).toMatchObject({ aside: true, staged: false, wanted: null });
      draw(stateOf({ ...staff, call }, desk), { details: LED });
      expect(told()).toMatchObject({ aside: false, staged: true, wanted: null }); // they called her themselves
      expect(page()).toContain(en.bar.run); // over the middle their panel is behind its button
      draw(stateOf(staff, desk), { details: LED });
      expect(told()).toMatchObject({ aside: true, staged: false, wanted: "class" });
      // And when they take the word from her while she has the rest of the lesson: the way to hand back is on it.
      draw(stateOf({ ...staff, led: false }, desk), { details: LED });
      expect(told()).toMatchObject({ aside: false, staged: true, wanted: null });
      draw(stateOf({ ...staff, led: false, speaker } as never, desk), { details: LED });
      expect(told()).toMatchObject({ aside: true, staged: false, wanted: "class" });
    });
    it("takes no panel from whoever teaches where the meeting never gave her the middle", () => {
      // A screen was shared all the while, or the meeting does not know how to move her: their panel was beside the
      // class throughout, and what they closed stays closed.
      const { draw, told } = mount();
      const SIDE = { ...MEETING, main: false };
      draw(stateOf(staff, desk), { details: LED, meeting: SIDE });
      draw(stateOf({ ...staff, call }, desk), { details: LED, meeting: SIDE });
      expect(told()).toMatchObject({ aside: false, staged: true, wanted: null });
      draw(stateOf(staff, desk), { details: LED, meeting: SIDE });
      expect(told()).toMatchObject({ aside: true, staged: false, wanted: null });
    });

    it("gives a person's whiteboard back when her server is away for longer than a moment", () => {
      for (const who of [{}, staff]) {
        const called = stateOf({ ...who, call }, desk);
        const { draw, told } = mount();
        draw(called, { details: LED });
        expect(told()).toMatchObject({ aside: false, staged: true });
        // Her class goes to another server in good order: a moment, and nothing moves.
        draw({ ...called, oneMoment: true }, { details: LED });
        wait(4_000);
        expect(told()).toMatchObject({ aside: false, staged: true });
        draw(called, { details: LED });
        expect(told()).toMatchObject({ aside: false, staged: true });
        // Her server is gone: nothing on her page could be pressed to get the whiteboard back, so it goes by itself.
        draw({ ...called, oneMoment: true }, { details: LED });
        wait(9_000);
        expect(told()).toMatchObject({ aside: false, staged: true });
        wait(2_000);
        expect(told()).toMatchObject({ stage: "in", aside: true, staged: false, wanted: "you" in who ? "class" : null });
        // She is back, and still at it.
        draw(called, { details: LED });
        expect(told()).toMatchObject({ aside: false, staged: true });
        // The same when it is this page that has no line to her.
        draw(called, { details: LED, connection: "reconnecting" });
        wait(11_000);
        expect(told()).toMatchObject({ aside: true, staged: false });
        draw(called, { details: LED });
        expect(told()).toMatchObject({ aside: false, staged: true });
        undo();
      }
      // A class of her own waits for her where it is, as before: there is no whiteboard to give back.
      const { draw, told } = mount();
      draw(hers);
      draw({ ...hers, oneMoment: true });
      wait(30_000);
      expect(told()).toMatchObject({ stage: "in", aside: false });
    });

    it("says at the side that the line to her is lost while she speaks beside a person's class", () => {
      const { draw, told } = mount();
      const retry = vi.fn();
      const called = stateOf({ call, caption: "A newton is a unit." });
      draw(called, { details: LED });
      expect(told()).toMatchObject({ aside: false, staged: true });
      draw(called, { details: LED, connection: "lost", problem: "lost", retry });
      expect(told()).toMatchObject({ stage: "in", aside: true, staged: false, wanted: "line" });
      draw(called, { details: LED, connection: "lost", problem: "lost", retry, meeting: { ...MEETING, main: false } });
      expect(page()).toContain(en.notice.lost);
      press(en.retry);
      expect(retry).toHaveBeenCalledTimes(1);
    });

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
      expect(told()).toEqual({ stage: "in", aside: true, staged: false, wanted: "line", waiting: 0, done: false });
      expect(page()).toContain(en.notice.lost);
      press(en.retry);
      expect(retry).toHaveBeenCalledTimes(1);
      // In the room again, but the class has not said how it stands: a person may have it by now.
      draw(hers, { connection: "reconnecting" });
      draw(classReducer(hers, { type: "connected", at: 8_000 }));
      expect(told()).toMatchObject({ aside: true, staged: false, wanted: null });
      draw(hers);
      expect(told()).toMatchObject({ aside: false });
      // With a person teaching there is nothing they miss at once.
      draw(theirs, { connection: "lost", problem: "lost" });
      expect(told()).toMatchObject({ aside: true, staged: false, wanted: null });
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
        expect(told()).toEqual({ stage: "in", aside: true, staged: false, wanted: details === HERS ? "line" : null, waiting: 0, done: false });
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

    it("goes on with an answer a learner is typing when it goes to the side and back, and with nothing of one that was sent", () => {
      const { draw } = mount();
      const asked = { ...(round as object), kind: "open", options: [] };
      const answer = vi.fn();
      const field = () => document.querySelector<HTMLTextAreaElement>(`textarea[aria-label="${en.question.textLabel}"]`)!;
      draw(stateOf({ led: false, round: asked as never }), { answer });
      type(field(), "It makes things mo");
      // Somebody takes the class over in the middle of it: the question is at the side now, and its seconds run on.
      draw(stateOf({ led: false, round: asked, speaker } as never), { answer });
      expect(field().value).toBe("It makes things mo");
      type(field(), "It makes things move");
      draw(stateOf({ led: false, round: asked as never }), { answer });
      expect(field().value).toBe("It makes things move");
      // Sent, it is no half answer any more: a field that comes for it again is empty, as it is on one screen.
      press(en.question.send);
      expect(answer).toHaveBeenCalledWith({ text: "It makes things move", spoken: false });
      draw(stateOf({ led: false, round: asked, speaker } as never), { answer });
      expect(field().value).toBe("");
      // And the same question asked once more is another one.
      type(field(), "It pu");
      draw(stateOf({ led: false, round: { ...asked, opens_at_ms: 5_500 } as never }), { answer });
      expect(field().value).toBe("");
    });

    it("goes on with the question a teacher is typing for the class when she is done, and the page goes to the side", async () => {
      vi.stubGlobal("matchMedia", (media: string) => ({ media, matches: media === "(min-width: 1024px)", addEventListener: () => undefined, removeEventListener: () => undefined }));
      vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
      const { draw } = mount();
      const askNow = vi.fn();
      const prompt = () => document.querySelector<HTMLTextAreaElement>(`textarea[placeholder="${en.assist.ask.promptPlaceholder}"]`);
      const choice = (letter: string) => document.querySelector<HTMLInputElement>(`input[aria-label="${en.reveal.option.replace("{{letter}}", letter)}"]`);
      // She explains a step over the main part; meanwhile they type what they will ask right after her.
      draw(stateOf({ ...staff, call } as never, desk), { details: LED }, { askNow });
      expect(prompt()).toBeNull();
      press(en.meet.askClass);
      type(prompt()!, "Which one is a unit of force?");
      type(choice("A")!, "newton");
      type(choice("B")!, "metre");
      press(en.assist.ask.addOption);
      // She is done: the class is theirs again, at the side, and the form is as they left it.
      draw(stateOf(staff, desk), { details: LED }, { askNow });
      expect(prompt()?.value).toBe("Which one is a unit of force?");
      expect([choice("A")?.value, choice("B")?.value, choice("E")?.value]).toEqual(["newton", "metre", ""]);
      // (The form is checked before it is sent, which takes a moment.)
      await act(async () => {
        button(en.assist.ask.send)!.click();
        await vi.advanceTimersByTimeAsync(0);
      });
      expect(askNow).toHaveBeenCalledWith({ prompt: "Which one is a unit of force?", options: ["newton", "metre"], seconds: 30 });
      expect(prompt()).toBeNull();
      // Asked, it is not there again when she comes once more; nor is one that was given up.
      draw(stateOf({ ...staff, call } as never, desk), { details: LED }, { askNow });
      expect(prompt()).toBeNull();
      press(en.meet.askClass);
      type(prompt()!, "And of length?");
      press(en.assist.ask.cancel);
      draw(stateOf(staff, desk), { details: LED }, { askNow });
      expect(prompt()).toBeNull();
      press(en.meet.askClass);
      expect(prompt()?.value).toBe("");
    });

    it("opens what a teacher was typing for the class by itself on a narrow screen, where it is behind a sheet over the main part", () => {
      vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
      const { draw } = mount();
      const prompt = () => document.querySelector<HTMLTextAreaElement>(`textarea[placeholder="${en.assist.ask.promptPlaceholder}"]`);
      draw(stateOf(staff, desk), { details: LED });
      press(en.meet.askClass);
      type(prompt()!, "Which one is a unit of force?");
      // She comes on for the step they called her for a moment ago.
      draw(stateOf({ ...staff, call } as never, desk), { details: LED });
      wait(1_000);
      expect(prompt()?.value).toBe("Which one is a unit of force?");
      // Without one, nothing opens over her.
      press(en.assist.ask.cancel);
      draw(stateOf(staff, desk), { details: LED });
      draw(stateOf({ ...staff, call } as never, desk), { details: LED });
      wait(1_000);
      expect(document.querySelector('[role="dialog"]')).toBeNull();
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
      expect(told()).toEqual({ stage: "over", aside: false, staged: false, wanted: null, waiting: 0, done: false });
      expect(page()).toContain(en.meet.goesOn);
      expect(page()).toContain("closes in 1:00");
      wait(59_000);
      expect(told()).toMatchObject({ aside: false });
      wait(2_000);
      expect(told()).toMatchObject({ stage: "over", aside: true });
      expect(page()).not.toContain(en.meet.goesOn);
      expect(page()).toContain(en.end.title); // the report is still there, at the side
      expect(page()).not.toContain("AI teacher"); // a class that is over, like any other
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
      expect(told()).toEqual({ stage: "over", aside: true, staged: false, wanted: "report", waiting: 0, done: false });
      expect(page()).toContain(en.meet.over);
      expect(page()).toContain(en.meet.micsOff);
      expect(page()).not.toContain(en.meet.goesOn);
      expect(page()).not.toContain("Lock viewers");
      press(en.meet.micsHow);
      expect(page()).toContain("Lock viewers");
    });

    it("opens nothing for somebody who comes when it is over already", () => {
      const { draw, told } = mount();
      draw(over("completed"), { stage: "over" });
      expect(told()).toEqual({ stage: "over", aside: true, staged: false, wanted: null, waiting: 0, done: false });
      expect(page()).not.toContain(en.meet.goesOn);
    });

    it("is there from the first slide on, and nothing jumps as the class begins", () => {
      const { draw } = mount();
      const door = { startsAtMs: 126_000 } as never;
      draw(initialClassState(), { stage: "waiting", door });
      const face = document.querySelector("[data-face]");
      expect(face).not.toBeNull();
      for (const text of ["Speed", "2:00"]) expect(page()).toContain(text);
      for (const never of [en.bar.ask, en.hand.short, en.lobby.testSound]) expect(page()).not.toContain(never); // nobody is there yet
      for (const stage of ["ready", "joining"] as const) {
        draw(initialClassState(), { stage, door });
        expect(page()).toContain("2:00");
      }
      draw(stateOf({ led: false, phase: "lobby", starts_at_ms: 126_000 }), { door });
      for (const text of ["2:00", en.lobby.testSound, en.bar.ask]) expect(page()).toContain(text);
      draw(hers, { door });
      expect(page()).not.toContain("2:00");
      expect(document.querySelector("[data-face]")).toBe(face);
    });

    describe("and the meeting's own button for raising a hand", () => {
      const raised = (hand: boolean | null) => ({ meeting: { ...MAIN, hand } });
      const up = (position: number) => stateOf({ led: false }, { type: "hand", t: 6_000, up: true, position });
      const mine = stateOf({ led: false }, { type: "hand", t: 6_000, up: true, position: 1 }, { type: "floor_yours", t: 6_100, seconds: 30 });
      const handed = () => {
        const [setHand, lower] = [vi.fn(), vi.fn()];
        const { draw } = mount(undefined, lower);
        return { setHand, lower, at: (state: ClassState, hand: boolean | null, over: Partial<AiClassController> = {}) => draw(state, { ...raised(hand), setHand, ...over }) };
      };

      it("is the one for her: what they do there she knows, and here is only their place in the queue", () => {
        const { at, setHand, lower } = handed();
        at(hers, false);
        expect(page()).not.toContain(en.hand.short);
        expect(setHand).not.toHaveBeenCalled();
        at(hers, true);
        expect(setHand.mock.calls).toEqual([[true]]);
        at(up(3), true);
        expect(page()).toContain("Number 3 in line");
        at(up(1), true);
        expect(page()).toContain(en.hand.next);
        at(up(1), false); // taken down there, by them or by a teacher
        expect(setHand.mock.calls).toEqual([[true], [false]]);
        expect(lower).not.toHaveBeenCalled();
      });

      it("goes down there once she has called them, and is not taken for a new one until then", () => {
        const { at, setHand, lower } = handed();
        at(up(1), true);
        at(mine, true);
        expect(lower).toHaveBeenCalledTimes(1);
        at(hers, true); // their turn is over, and the meeting has not taken the hand down
        expect(lower).toHaveBeenCalledTimes(1);
        expect(setHand).not.toHaveBeenCalled();
        at(hers, false);
        at(hers, true); // another question
        expect(setHand.mock.calls).toEqual([[true]]);
      });

      it("can be used again while it is their turn, for the next question", () => {
        const { at, setHand, lower } = handed();
        at(up(1), true);
        at(mine, true);
        at(mine, false);
        at(mine, true);
        expect(setHand).not.toHaveBeenCalled();
        at(hers, true);
        expect(setHand.mock.calls).toEqual([[true]]);
        expect(lower).toHaveBeenCalledTimes(1);
      });

      it("stays up when the class was not there for a moment: she is told again", () => {
        const { at, setHand, lower } = handed();
        at(up(2), true);
        at(hers, true); // back from another server, or a broken line: it does not know of it
        expect(setHand.mock.calls).toEqual([[true]]);
        expect(lower).not.toHaveBeenCalled();
      });

      it("is for the person who teaches, in a class she only helps in; and staff have no hand to raise with her", () => {
        const { at, setHand, lower } = handed();
        at(stateOf({}), true, { details: LED });
        at(stateOf({ ...staff, led: false }), true);
        at(initialClassState(), true);
        expect(setHand).not.toHaveBeenCalled();
        expect(lower).not.toHaveBeenCalled();
      });

      it("is on this page where the meeting does not tell of it", () => {
        const { at, setHand } = handed();
        at(hers, null);
        expect(setHand).not.toHaveBeenCalled();
        press(en.hand.short);
        expect(setHand.mock.calls).toEqual([[true]]);
        at(up(2), null);
        press("Number 2 in line");
        expect(setHand.mock.calls).toEqual([[true], [false]]);
      });
    });

    describe("on a phone, whose whole screen the meeting gave up for something that needed them", () => {
      const LENT = { ...MEETING, lent: true };
      const quiet = stateOf({});
      const asked = stateOf({ round });
      const inClass = (over: Partial<AiClassController> = {}): Partial<AiClassController> => ({ details: LED, meeting: LENT, ...over });

      it("gives the screen back a while after the question, and says so once", () => {
        const { draw, told } = mount();
        draw(asked, inClass());
        expect(page()).not.toContain(en.meet.goesOn);
        wait(30_000);
        expect(told()).toMatchObject({ wanted: "question r1", done: false });
        expect(page()).not.toContain(en.meet.goesOn);
        draw(quiet, inClass());
        expect(page()).toContain("closes in 0:12");
        wait(11_000);
        expect(told()).toMatchObject({ wanted: null, done: false });
        wait(2_000);
        expect(told()).toMatchObject({ wanted: null, done: true });
        expect(page()).not.toContain(en.meet.goesOn);
        // The meeting has taken the screen back. The next question begins anew.
        draw(quiet, inClass({ meeting: { ...MEETING, visible: false } }));
        expect(told()).toMatchObject({ done: false });
        draw(asked, inClass());
        draw(quiet, inClass());
        expect(page()).toContain("closes in 0:12");
        press(en.meet.back);
        expect(told()).toMatchObject({ done: true });
        // Something new before the meeting has done so: not done with that.
        draw(asked, inClass());
        expect(told()).toMatchObject({ wanted: "question r1", done: false });
      });

      it("stays for somebody who says so, or who has begun to ask", () => {
        for (const stays of [
          () => press(en.meet.stay),
          () => act(() => void document.querySelector("textarea")!.dispatchEvent(new Event("pointerdown", { bubbles: true }))),
        ]) {
          const { draw, told } = mount();
          draw(quiet, inClass());
          stays();
          wait(60_000);
          expect(told()).toMatchObject({ done: false });
          expect(page()).not.toContain("closes in");
          expect(button(en.meet.stay)).toBeUndefined();
          // Also over the next question: they are here because they want to be.
          draw(asked, inClass());
          draw(quiet, inClass());
          wait(60_000);
          expect(told()).toMatchObject({ done: false });
          press(en.meet.back);
          expect(told()).toMatchObject({ done: true });
          // That was for this time: brought back for the next question, it goes by itself again.
          draw(quiet, inClass({ meeting: { ...MEETING, visible: false } }));
          draw(asked, inClass());
          draw(quiet, inClass());
          expect(page()).toContain("closes in 0:12");
          undo();
        }
      });

      it("only offers the way back to whoever runs the class, and to a learner with something private", () => {
        const { draw, told } = mount();
        draw(stateOf({ ...staff, led: false, speaker } as never), { meeting: LENT }, { floor: "mine" });
        expect(told()).toMatchObject({ wanted: "class", done: false });
        wait(60_000);
        expect(told()).toMatchObject({ done: false });
        press(en.meet.back);
        expect(told()).toMatchObject({ wanted: "class", done: true });
        undo();
        const care = { type: "my_doubt", t: 6_500, id: "d1", text: "", state: "care", say: "Call 112." };
        const hurt = mount();
        hurt.draw(stateOf({}, care), inClass({ readAnswer: vi.fn() }));
        wait(60_000);
        expect(hurt.told()).toMatchObject({ done: false });
        expect(button(en.meet.back)).toBeDefined();
      });

      it("has nothing to give back where the person opened it, or beside the whiteboard", () => {
        const { draw, told } = mount();
        draw(asked, inClass({ meeting: MEETING }));
        draw(quiet, inClass({ meeting: MEETING }));
        wait(60_000);
        expect(page()).not.toContain(en.meet.goesOn);
        expect(told()).toMatchObject({ done: false });
      });

      it("gives it back after the class too", () => {
        const { draw, told } = mount();
        draw(quiet, inClass());
        draw(over("ended_by_staff"), inClass({ stage: "over" }));
        expect(page()).toContain("Riya has left this class");
        wait(17_000);
        expect(told()).toMatchObject({ stage: "over", aside: true, done: true });
      });
    });

    describe("on a phone held sideways, where it lies over all of the meeting", () => {
      const OVER = { ...MEETING, closable: true };
      const LENT = { ...OVER, lent: true };
      const quiet = stateOf({});
      const asked = stateOf({ round });
      const at = (meeting: AiClassController["meeting"], more: Partial<AiClassController> = {}): Partial<AiClassController> => ({ details: LED, meeting, ...more });
      const ways = () => [...document.querySelectorAll("button")].filter((b) => b.textContent?.trim() === en.meet.back).length;

      it("has one way back on whatever it shows, and the meeting is told each time it is used", () => {
        const early = { stage: "waiting" as const, door: { startsAtMs: 126_000 } as never };
        const shown: [ClassState, Partial<AiClassController>][] = [
          [quiet, {}], [asked, {}], [initialClassState(), {}], [initialClassState(), early], [initialClassState(), { stage: "error" }],
          [over("ended_by_staff"), { stage: "over" }], [quiet, { connection: "lost", problem: "lost" }],
          [initialClassState(), { stage: "refused", refusal: { reason: "credits" } as never, role: "assistant" }],
        ];
        for (const [state, more] of shown) {
          const { draw, close } = mount();
          draw(state, at(OVER, more));
          expect(ways()).toBe(1);
          press(en.meet.back);
          press(en.meet.back);
          expect(close).toHaveBeenCalledTimes(2);
          // Elsewhere the meeting has its own.
          draw(state, at(MEETING, more));
          expect(ways()).toBe(0);
          undo();
        }
      });

      it("is not in the way of the main part, which the meeting closes itself", () => {
        const { draw } = mount();
        draw(hers, { meeting: { ...MAIN, closable: true } });
        expect(ways()).toBe(0);
      });

      it("counts down in the same line once what it was opened for is over, anew each time, and never offers two ways", () => {
        const { draw, close, told } = mount();
        for (let round = 0; round < 2; round += 1) {
          draw(asked, at(LENT));
          expect(page()).not.toContain("closes in");
          expect(ways()).toBe(1);
          draw(quiet, at(LENT));
          expect(page()).toContain("closes in 0:12");
          expect(page()).not.toContain(en.meet.goesOn);
          expect(ways()).toBe(1);
          wait(8_000);
          expect(told()).toMatchObject({ done: false });
        }
        press(en.meet.stay);
        wait(60_000);
        expect(told()).toMatchObject({ done: false });
        expect(page()).not.toContain("closes in");
        press(en.meet.back);
        expect(told()).toMatchObject({ done: true });
        expect(close).not.toHaveBeenCalled();
      });

      it("can be left in the middle of a question", () => {
        const { draw, close } = mount();
        draw(asked, at(LENT));
        press(en.meet.back);
        expect(close).toHaveBeenCalledTimes(1);
      });

      it("gives what is asked the room there is: her words and her picture wait, and her name is said once", () => {
        const { draw } = mount();
        const called = stateOf({ round, call, caption: "Speed is distance by time." } as never);
        const option = () => document.querySelector("button[aria-pressed]")!.className.split(" ");
        draw(called, at(LENT));
        expect(option()).toContain("min-h-11");
        expect(document.querySelector("main")!.textContent).not.toContain("Speed is distance by time.");
        expect(document.querySelectorAll("h1")).toHaveLength(1);
        expect(page()).not.toContain(en.meet.helper);
        draw(called, at({ ...MEETING, lent: true }));
        expect(option()).toContain("min-h-14");
        expect(document.querySelector("main")!.textContent).toContain("Speed is distance by time.");
        expect(page()).toContain(en.meet.helper);
        // Nothing asked: she is heard and read again.
        draw(stateOf({ call, caption: "Speed is distance by time." } as never), at(LENT));
        expect(document.querySelector("main")!.textContent).toContain("Speed is distance by time.");
      });
    });

    it("shows beside a person who teaches what is asked now: not a question whose time is up, nor what she was stopped in", () => {
      const { draw, told } = mount();
      // (What was read out for somebody who cannot see it is still on the page.)
      const panel = () => document.querySelector("main")!.textContent;
      const close = { type: "quiz_close", t: 25_000, seq: 11, round_id: "r1" };
      const asked = { led: false, round, speaker } as never;
      draw(stateOf(asked));
      expect(panel()).toContain("What is force?");
      expect(told()).toMatchObject({ aside: true, staged: false, wanted: "question r1" });
      draw(stateOf(asked, close));
      expect(panel()).not.toContain("What is force?");
      expect(told()).toMatchObject({ aside: true, staged: false, wanted: null });
      // Whoever leads put the question: she goes on with it at once, and it stays until then.
      const led = { details: LED };
      draw(stateOf({ led: true, round }, close), led);
      expect(panel()).toContain("What is force?");
      const reveal = (kind: string) => ({
        type: "quiz_reveal", t: 6_100, seq: 11, round_id: "r0", kind, counts: [], answered: 3, people: 3, percent_correct: null, fastest: null,
        correct_index: null, correct_text: null,
      });
      draw(stateOf({ led: true }, reveal("guess")), led);
      expect(panel()).toContain(en.thanks);
      draw(stateOf({ led: false, speaker } as never, reveal("guess")));
      expect(panel()).not.toContain(en.thanks);
      // How it went for them is theirs to read.
      draw(stateOf({ led: false, speaker } as never, reveal("numeric")));
      expect(panel()).toContain(en.reveal.title);
      // Called for something, she goes on: what she shows is news again.
      draw(stateOf({ led: true, call } as never, reveal("guess")), led);
      expect(panel()).toContain(en.thanks);
    });

    it("says once that they have the class, with one way to give it back", () => {
      const { draw } = mount();
      draw(stateOf({ ...staff, led: false, speaker } as never, desk), {}, { floor: "mine" });
      expect(page()).toContain(en.meet.yours);
      expect(page()).not.toContain(en.notice.floorMine);
      expect(button(en.assist.speak.giveBack)).toBeDefined();
      expect(button(en.notice.floorGiveBack)).toBeUndefined();
    });

    it("has no way back to offer where the meeting put it at the side anyway", () => {
      const { draw } = mount();
      draw(hers, { meeting: MEETING });
      draw(over("completed"), { stage: "over", meeting: MEETING });
      expect(page()).not.toContain(en.meet.goesOn);
    });
  });
});

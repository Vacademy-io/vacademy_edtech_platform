// @vitest-environment jsdom
import { act, useSyncExternalStore } from "react";
import i18n from "i18next";
import { createRoot, type Root } from "react-dom/client";
import { initReactI18next } from "react-i18next";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import { classReducer, initialClassState, type ClassState } from "@/lib/ai-class/class-state";
import { NO_ASSIST, NO_SPEAKER_VIEW, NO_TURN, type AiClassController, type ClassAssist } from "@/lib/ai-class/controller";
import type { AnswersEvent, ClassEvent, ClassSummary, DeskDoubt, DeskTaken, MyQuestion, SnapshotEvent, WrittenAnswer } from "@/lib/ai-class/protocol";
import en from "@/locales/en/aiClass.json";

import { AssistantPanel } from "./AssistantPanel";
import { ClassSummaryCard } from "./ClassSummaryCard";
import { DoubtsPanel } from "./Doubts";
import { EndReport } from "./EndReport";
import { NoticeStrips } from "./Notices";
import type { LookAt } from "./OwnQuestions";
import { useDoubtDraft } from "./use-doubt-draft";
import { useDeskWork, type DeskWork } from "./use-desk-work";
import type { OwnCamera } from "./use-own-camera";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

const snapshot = (over: Partial<SnapshotEvent> = {}): SnapshotEvent => ({
  type: "snapshot", t: 5_000, server_ms: 5_000, seq: 10, phase: "teaching",
  progress: { topic_index: 0, topic_count: 1, topic_title: "Speed", done: 0, total: 2, percent: 0 },
  starts_at_ms: 1_000, class: { id: "c", title: "Speed", teacher_name: "Riya", language: "en" },
  board: { topic_id: "t1", ops: [] }, caption: null, round: null, reveal: null,
  you: { points: 0, streak: 0, rank: 1, of: 1, correct: 0, answered: 0 },
  leaderboard: [], doubts: [], my_doubts: [], my_questions: [], people: 12, hand: false, staff: false, paused: false, handover: false, ...over,
});
const state = (over: Partial<SnapshotEvent>, ...events: object[]): ClassState =>
  events.reduce<ClassState>(
    (s, event) => classReducer(s, { type: "event", event: event as ClassEvent, at: 6_000 }),
    classReducer(initialClassState(), { type: "event", event: snapshot(over), at: 5_000 }),
  );
const run = (s: ClassState, ...actions: Parameters<typeof classReducer>[1][]) => actions.reduce(classReducer, s);
const camera = { supported: true, on: false, failed: false, stream: null, turnOn: () => undefined, turnOff: () => undefined } as unknown as OwnCamera;

describe("learners' questions on the screen", () => {
  let box: HTMLDivElement;
  let root: Root;
  const calls = {
    askDoubt: vi.fn(), tryAgain: vi.fn(), readAnswer: vi.fn(), closeAnswer: vi.fn(), openPrivate: vi.fn(), keepPrivate: vi.fn(), askAgain: vi.fn(),
    upvote: vi.fn(),
  };
  const controller = (s: ClassState, assist: Partial<ClassAssist> = {}, over: object = {}) =>
    ({
      stage: "in", connection: "connected", heard: true, state: s, details: { teacherName: "Riya", title: "Speed" }, serverNow: () => 6_000,
      unblockSound: async () => undefined,
      assist: { ...NO_ASSIST, ...assist }, speakerView: NO_SPEAKER_VIEW, ownTurn: NO_TURN, ...calls, ...over,
    }) as unknown as AiClassController;
  const show = (what: React.ReactNode) => act(() => root.render(what));
  const text = () => box.textContent ?? "";
  /** Who has the keyboard: a button that was pressed and is gone would leave it to the page. (It is moved a moment after the screen has changed.) */
  const heldBy = async () => {
    await act(async () => undefined);
    return document.activeElement === document.body ? null : document.activeElement;
  };
  const button = (label: string, place = 0) => [...box.querySelectorAll("button")].filter((b) => b.textContent?.trim() === label)[place];
  const press = (label: string, place = 0) => act(() => button(label, place)!.click());
  const enter = (place = 0) =>
    act(() => void areas()[place].dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", bubbles: true, cancelable: true })));
  const areas = () => [...box.querySelectorAll("textarea")];
  const type = (value: string, place = 0) =>
    act(() => {
      const area = areas()[place];
      Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, "value")!.set!.call(area, value);
      area.dispatchEvent(new Event("input", { bubbles: true }));
    });

  beforeAll(async () => {
    await i18n.use(initReactI18next).init({ lng: "en", resources: { en: { aiClass: en } }, interpolation: { escapeValue: false } });
  });
  beforeEach(() => {
    vi.useFakeTimers();
    box = document.body.appendChild(document.createElement("div"));
    root = createRoot(box);
    Object.values(calls).forEach((call) => call.mockReset());
  });
  afterEach(() => {
    act(() => root.unmount());
    box.remove();
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  describe("to the learner who asks", () => {
    const mine = (id: number, over: Partial<MyQuestion>): object => ({
      type: "my_doubt", t: 5_500 + id, id: `d${id}`, text: `Question ${id}?`, state: "answered", mine: true, answer: null, by: null, ...over,
    });
    const care = { state: "care", text: "", say: "Thank you for telling us." } as const;
    const ask = (s: ClassState, look: LookAt | null = null) =>
      show(<Asking s={s} look={look} />);
    const Asking: React.FC<{ s: ClassState; look: LookAt | null }> = ({ s, look }) => {
      const [draft, setDraft] = useDoubtDraft();
      return <DoubtsPanel controller={controller(s)} teacherName="Riya" draft={draft} setDraft={setDraft} look={look} />;
    };

    it("shows the answer with who gave it and where it is from, and takes a 'still not clear' once", () => {
      ask(state({ written: true }, mine(1, { answer: "Blue light scatters most.", by: "ai", part: "Light", more: true })));
      for (const said of ["Question 1?", "Riya (AI)", "Blue light scatters most.", "From: Light"]) expect(text()).toContain(said);
      expect(calls.readAnswer).toHaveBeenCalledWith("d1"); // it is on their screen
      press(en.doubts.own.again);
      expect(calls.askAgain).toHaveBeenCalledWith("d1");
    });

    it("says of each question where it stands, in the words that fit the class", () => {
      const said = (over: Partial<MyQuestion>, snap: Partial<SnapshotEvent> = {}) => {
        ask(state({ written: true, ...snap }, mine(1, over)));
        return text();
      };
      expect(said({ state: "reading" })).toContain("Riya is reading your question.");
      expect(said({ state: "reading", answer: "Because." })).toContain("Riya is explaining it once more.");
      expect(said({ state: "waiting" })).toContain(en.doubts.waiting);
      expect(said({ state: "shown" })).toContain("Waiting for Riya, who takes the ones with the most votes");
      expect(said({ state: "shown" }, { led: true })).toContain(en.doubts.own.shownLed);
      expect(said({ state: "held" })).toContain(en.doubts.own.held);
      expect(said({ state: "chat" })).toContain("Riya has read it.");
      expect(said({ state: "answered" })).toContain(en.doubts.own.aloud);
      expect(said({ answer: "No.", by: "staff", name: "Asha", corrected: true })).toContain("Corrected by Asha, your teacher");
      expect(said({ answer: "No.", by: "staff", name: "Asha" })).toContain("Asha, your teacher");
      expect(said({ answer: "Yes.", by: "ai", mine: false })).toContain(en.doubts.voted);
      const round = {
        round_id: "q1", opens_at_ms: 5_000, closes_at_ms: 65_000, seconds: 60, kind: "open", purpose: "check", prompt: "Why?", options: [], graded: true,
        answered: 0, concept_id: "c", title: "Why", index: 1,
      };
      expect(said({ state: "reading" }, { phase: "quiz", round: round as never })).toContain("Riya reads it when the class question is over.");
    });

    it("shows the newest three, the rest when asked, a greeting only while it is the last, and nothing twice", () => {
      const answered = { type: "doubt_answer", t: 5_600, seq: 11, id: "d1", by: "Priya", question: "Question 1?", text: "Aloud: because." };
      const s = state(
        { written: true }, answered, mine(1, { answer: "Aloud: because.", by: "aloud" }), mine(2, { state: "chat", text: "Good morning" }),
        ...[3, 4, 5].map((id) => mine(id, { state: "shown" })),
      );
      ask({ ...s, doubts: { ...s.doubts, answering: null } });
      expect(text().indexOf("Question 5?")).toBeLessThan(text().indexOf("Question 4?"));
      expect(text()).not.toContain("Question 1?");
      expect(text()).not.toContain("Good morning");
      press("Show all (4)");
      expect(text().match(/Aloud: because\./g)).toHaveLength(1);
      expect(text()).not.toContain("Good morning");
    });

    it("keeps an older one that was new on the screen after it was read", () => {
      const s = state({ written: true }, ...[2, 3, 4, 5].map((id) => mine(id, { state: "held" })), mine(1, { answer: "Now you know.", by: "staff", name: "Asha" }));
      ask(s);
      expect(text()).toContain("Now you know.");
      ask(classReducer(s, { type: "answer_read", id: "d1", at: 6_100 }));
      expect(text()).toContain("Now you know.");
      expect(text()).toContain("Show all (5)");
    });

    it("says beside the box who answers, only where that is so, and why a question was not taken", () => {
      ask(state({ written: true }));
      expect(text()).toContain("Riya answers here if it was taught in class, and the class does not see it.");
      expect(text()).not.toContain(en.doubts.emptyBody);
      ask(classReducer(state({ written: true }), { type: "doubt", text: "Why?", ref: "r1", at: 6_000 }));
      type("And how?"); // one at a time: how the first stands could not be told any more
      enter();
      expect(calls.askDoubt).not.toHaveBeenCalled();
      type("");
      ask(state({}));
      expect(text()).not.toContain("answers here if");
      expect(text()).toContain(en.doubts.emptyBody);
      for (const reason of ["short", "held", "full"] as const) {
        const asked = classReducer(state({ written: true }), { type: "doubt", text: "??", ref: "r1", at: 6_000 });
        ask(classReducer(asked, { type: "event", event: { type: "doubt_refused", t: 6_100, reason, ref: "r1" }, at: 6_100 }));
        expect(text()).toContain(en.doubts.refused[reason]);
      }
    });

    it("shows what a learner in trouble is told, with the numbers to call, and never their own words", () => {
      const say = "The people who run this class can read it. Call 112 or 1098.\n\n112 पर call कीजिए।";
      ask(state({ written: true }, { ...mine(1, { state: "care", text: "", say }) }));
      expect([...box.querySelectorAll("a")].map((a) => a.getAttribute("href"))).toEqual(["tel:112", "tel:1098", "tel:112"]);
      expect(text()).toContain(en.doubts.private.title);
      expect(text()).not.toContain(en.doubts.own.title);
      ask(state({ written: true }, { ...mine(1, { state: "care", text: "", say, answer: "I am calling you now.", by: "staff", name: "Asha" }) }));
      expect(text()).toContain("I am calling you now.");
      expect(text()).toContain("Asha, your teacher");
      press(en.doubts.private.close);
      expect(calls.closeAnswer).toHaveBeenCalledWith("d1");
    });

    it("is one card, however many private messages there are: what a person wrote first, and nothing twice", () => {
      ask(state(
        { written: true }, mine(1, care), mine(2, { ...care, say: "They can read it." }),
        mine(3, { ...care, say: "They can read it.", answer: "I am here.", by: "staff", name: "Asha" }),
        { ...mine(1, { ...care, answer: "Stay after the class.", by: "staff", name: "Omar" }), t: 5_900 }, // the last word, on the first message
      ));
      expect(box.querySelectorAll(`section[aria-label="${en.doubts.private.title}"]`)).toHaveLength(1);
      const at = ["Omar, your teacher", "Stay after the class.", "Asha, your teacher", "I am here.", "They can read it.", care.say].map((said) => text().indexOf(said));
      expect(at).toEqual([...at].sort((a, b) => a - b));
      expect(at[0]).toBeGreaterThan(-1);
      expect(text().match(/They can read it\./g)).toHaveLength(1);
      expect(calls.readAnswer.mock.calls.map(([id]) => id).sort()).toEqual(["d1", "d2", "d3"]);
      press(en.doubts.private.close);
      expect(calls.closeAnswer.mock.calls).toEqual([["d3"], ["d2"], ["d1"]]);
    });

    it("opens what was told in private a while ago only when it is asked for", async () => {
      const s = state({ written: true, my_questions: [{ id: "d1", ...care, folded: true }] });
      ask(s);
      expect(text()).toContain(en.doubts.private.title);
      expect(text()).not.toContain(care.say);
      expect(areas()).toHaveLength(1); // the box for questions
      press(en.notice.read);
      expect(calls.openPrivate).toHaveBeenCalled();
      const heard = box.querySelector("section [aria-live]")!; // there before the words, so that they are read out
      ask(classReducer(s, { type: "private_opened", at: 6_000 }));
      expect(heard.textContent).toBe(care.say);
      expect(button(en.notice.read)).toBeUndefined();
      expect((await heldBy())?.getAttribute("aria-label")).toBe(en.doubts.private.title);
      // Something new is said openly; the rest stays as it was.
      ask(classReducer(s, { type: "event", event: mine(2, { ...care, say: "They can read it." }) as ClassEvent, at: 6_100 }));
      expect(text()).toContain("They can read it.");
      expect(text()).not.toContain(care.say);
      press(en.doubts.private.earlier);
      expect(calls.openPrivate).toHaveBeenCalledTimes(2);
    });

    it("lets them write on in private, and says how the last message stands beside that box alone", async () => {
      const s = state({ written: true }, mine(1, care), mine(2, { ...care, say: "They can read it." }));
      const sent = (from: ClassState) => classReducer(from, { type: "doubt", text: "yes", ref: "k1", about: "d2", at: 6_000 });
      ask(s);
      type("yes", 1);
      enter(1);
      expect(calls.askDoubt).not.toHaveBeenCalled(); // half a message must not go out
      button(en.doubts.private.send).focus();
      press(en.doubts.private.send);
      expect(calls.askDoubt).toHaveBeenLastCalledWith("yes", false, "d2");
      expect(areas()[1].value).toBe(""); // somebody may be looking over their shoulder
      expect((await heldBy())?.textContent).toBe(en.doubts.private.send); // it is off now, and still their place
      ask(sent(s));
      expect(text()).toContain(en.doubts.private.sending);
      expect(text()).not.toContain(en.doubts.sending);
      type("and my brother", 1);
      press(en.doubts.private.send); // one at a time
      expect(calls.askDoubt).toHaveBeenCalledTimes(1);
      type("What is g?");
      enter();
      expect(calls.askDoubt).toHaveBeenLastCalledWith("What is g?", false);
      const failed = run(sent(s), { type: "doubt_left", ref: "k1", at: 6_100 }, { type: "tick", at: 14_000 });
      // An ordinary question asked since changes nothing about this one.
      ask(run(failed, { type: "doubt", text: "What is g?", ref: "k2", at: 15_000 }, { type: "event", event: { ...mine(8, { text: "What is g?" }), ref: "k2" } as ClassEvent, at: 15_100 }));
      expect(text()).toContain(en.doubts.private.notTaken);
      expect(text()).not.toContain(en.doubts.notTaken);
      expect(areas()[1].value).toBe("and my brother");
      press(en.retry);
      expect(calls.tryAgain).toHaveBeenLastCalledWith("k1");
      ask(run(failed, { type: "event", event: { ...mine(3, { ...care, say: "They can read it." }), ref: "k1" } as ClassEvent, at: 16_000 }));
      expect(text()).not.toContain(en.doubts.private.notTaken);
      expect(text()).not.toContain(en.doubts.private.sent); // they are writing the next one
      type("", 1);
      expect(text()).toContain(en.doubts.private.sent);
      ask(run(sent(s), { type: "event", event: { type: "doubt_refused", t: 6_100, reason: "full", ref: "k1" }, at: 6_100 }));
      expect(text()).toContain(en.doubts.private.refused);
      expect(text()).not.toContain(en.doubts.refused.full);
      expect(button(en.retry)).toBeUndefined();
    });

    it("can be written on when three questions wait, and what was begun goes when it is put away", () => {
      const three = [1, 2, 3].map((id) => mine(id, { state: "shown" }));
      const s = state({}, ...three, mine(4, care));
      ask(s);
      expect(text()).toContain(en.doubts.limit);
      type("yes"); // the only box there is
      press(en.doubts.private.close);
      expect(calls.closeAnswer.mock.calls).toEqual([["d4"]]);
      expect(areas()[0].value).toBe("");
    });

    it("says that a private message did not arrive even after the card was put away", () => {
      const away = run(
        state({ written: true }, mine(1, care)), { type: "doubt", text: "yes", ref: "k1", about: "d1", at: 6_000 }, { type: "answer_closed", id: "d1", at: 6_100 },
      );
      ask(away);
      expect(text()).not.toContain(en.doubts.private.title);
      const failed = run(away, { type: "doubt_left", ref: "k1", at: 6_200 }, { type: "tick", at: 14_000 });
      ask(failed);
      expect(text()).toContain(en.doubts.private.notTaken);
      expect(calls.readAnswer).toHaveBeenCalledWith("k1"); // that is on their screen
      expect(text()).not.toContain(care.say);
      press(en.retry);
      expect(calls.tryAgain).toHaveBeenCalledWith("k1");
      press(en.doubts.private.close);
      expect(calls.closeAnswer).toHaveBeenCalledWith("d1");
      ask(run(failed, { type: "answer_closed", id: "d1", at: 15_000 }));
      expect(text()).not.toContain(en.doubts.private.title);
    });

    it("says how much room is left in what they write in private, and keeps it open while they do", () => {
      ask(state({ written: true }, mine(1, care)));
      type("a".repeat(179), 1);
      expect(calls.keepPrivate).toHaveBeenLastCalledWith(false);
      expect(text()).not.toContain("characters left");
      type("a".repeat(180), 1);
      expect(text()).toContain("60 characters left");
      for (const nothing of ["", "\n "]) {
        type(nothing, 1);
        expect(calls.keepPrivate).toHaveBeenLastCalledWith(true); // there is nothing to lose
        type("a", 1);
      }
    });

    it("has no box to go on in private while a server that knows of no such thing has the class", () => {
      const old = state({ written: true }, mine(1, care));
      ask({ ...old, doubts: { ...old.doubts, privately: false } }); // it would put it on the class's list
      expect(text()).toContain(care.say);
      expect(areas()).toHaveLength(1); // the one for questions
      const aside = { text: "yes", spoken: false, leftAt: 1, id: null, ref: "k1", about: "d1", status: "not_taken" } as const;
      ask({ ...old, doubts: { ...old.doubts, privately: false, aside } });
      expect(text()).toContain(en.doubts.private.notTaken);
      expect(button(en.retry)).toBeUndefined();
    });

    it("tells above the class that something they wrote did not arrive, until they have seen that where they wrote it", () => {
      const onLook = vi.fn();
      const strips = (s: ClassState) => {
        show(<NoticeStrips controller={controller(s)} onLook={onLook} />);
        act(() => void vi.advanceTimersByTime(1_300));
      };
      const s = state({ written: true }, mine(1, care), mine(2, { answer: "Because.", by: "ai" }));
      const lost = (over: object) =>
        run({ ...s, doubts: { ...s.doubts, own: s.doubts.own.map((q) => ({ ...q, unread: q.id === "d2" })) } },
          { type: "doubt", text: "Why?", ref: "k1", at: 6_000, ...over }, { type: "doubt_left", ref: "k1", at: 6_100 }, { type: "tick", at: 14_000 });
      strips(lost({}));
      expect(text()).toContain(en.notice.notSent); // before what they can read later as well
      expect(text()).not.toContain("Riya answered your question.");
      press(en.retry);
      expect(calls.tryAgain).toHaveBeenCalledWith("k1");
      strips(run(lost({}), { type: "answer_read", id: "k1", at: 15_000 }));
      expect(text()).not.toContain(en.notice.notSent);
      expect(text()).toContain("Riya answered your question.");
      strips(lost({ about: "d1" }));
      press(en.retry);
      expect(calls.tryAgain).toHaveBeenCalledTimes(2);
      // An older server has the class now, which knows of nothing private: only their question can go there.
      const elsewhere = (now: ClassState) => ({ ...now, doubts: { ...now.doubts, privately: false } });
      strips(elsewhere(lost({ about: "d1" })));
      expect(button(en.retry)).toBeUndefined();
      press(en.notice.read);
      expect(onLook.mock.calls).toEqual([["d1"]]);
      strips(elsewhere(lost({})));
      expect(button(en.retry)).toBeDefined();
      onLook.mockReset();
      // Refused, it would be refused again: beside the box stands why.
      const refused = { type: "doubt_refused", t: 6_100, reason: "full", ref: "k1" } as ClassEvent;
      strips(run(s, { type: "doubt", text: "yes", ref: "k1", about: "d1", at: 6_000 }, { type: "event", event: refused, at: 6_100 }));
      expect(button(en.retry)).toBeUndefined();
      press(en.notice.read);
      expect(onLook).toHaveBeenCalledWith("d1");
    });

    it("tells of an answer above the class, but not one already in view, and never in the middle of a question", () => {
      const onLook = vi.fn();
      const strips = (s: ClassState) => show(<NoticeStrips controller={controller(s)} onLook={onLook} />);
      const unread = state({ written: true }, mine(1, { answer: "Because.", by: "ai" }));
      strips(unread);
      expect(text()).toBe(""); // for a moment: it may be read where it is
      act(() => void vi.advanceTimersByTime(1_300));
      expect(text()).toContain("Riya answered your question.");
      press(en.notice.read);
      expect(onLook).toHaveBeenCalledWith("d1");
      strips(classReducer(unread, { type: "answer_read", id: "d1", at: 6_100 }));
      expect(text()).toBe("");
      strips(state({ written: true }, mine(2, { answer: "Yes.", by: "staff", name: "Asha", mine: false })));
      act(() => void vi.advanceTimersByTime(1_300));
      expect(text()).toContain("Asha answered a question you voted for.");
      // Nobody has replied to a private message yet, and the line must not say so.
      strips(state({ written: true }, mine(3, { state: "care", text: "", say: "Call 112." })));
      act(() => void vi.advanceTimersByTime(1_300));
      expect(text()).toContain(en.notice.notePrivate);
      expect(text()).not.toContain(en.notice.answerPrivate);
      strips(state({ written: true }, mine(3, { state: "care", text: "", say: "Call 112.", answer: "I am here.", by: "staff", name: "Asha" })));
      act(() => void vi.advanceTimersByTime(1_300));
      expect(text()).toContain(en.notice.answerPrivate);
      strips({ ...unread, floor: { state: "open", name: "Amit", mine: { endsAtMs: 99_000 } as never } as never });
      act(() => void vi.advanceTimersByTime(1_300));
      expect(text()).toBe("");
    });

    it("keeps a private reply shut on a screen they share in a meeting, and counts nothing as read there or behind a closed panel", () => {
      const s = state({ written: true }, mine(1, { ...care, answer: "Stay after the class.", by: "staff", name: "Omar" }), mine(2, { answer: "Because.", by: "ai" }));
      const at = (over: object) => controller(s, {}, { meeting: { mic: false, sharing: false, visible: true, main: false, lent: false, ...over } });
      const page = (over: object) => show(<DoubtsPanel controller={at(over)} teacherName="Riya" draft={{ text: "", spoken: false }} setDraft={() => undefined} />);
      const strips = (over: object) => {
        show(<NoticeStrips controller={at(over)} onLook={() => undefined} />);
        act(() => void vi.advanceTimersByTime(1_300));
      };
      page({ visible: false });
      expect(text()).toContain("Stay after the class.");
      expect(calls.readAnswer).not.toHaveBeenCalled();
      page({ sharing: true });
      expect(text()).toContain(en.assist.private.sharing);
      expect(text()).toContain("Because."); // an answer about the lesson is nobody's secret
      for (const secret of ["Stay after the class.", "Omar", care.say]) expect(text()).not.toContain(secret);
      expect(calls.readAnswer.mock.calls).toEqual([["d2"]]);
      strips({ sharing: true });
      expect(text()).not.toContain(en.notice.answerPrivate);
      strips({});
      expect(text()).toContain(en.notice.answerPrivate);
      page({});
      expect(text()).toContain("Stay after the class.");
      expect(calls.readAnswer).toHaveBeenCalledWith("d1");
    });

    it("brings the one that was asked for into view", () => {
      const into = vi.fn();
      Element.prototype.scrollIntoView = into;
      vi.stubGlobal("requestAnimationFrame", (go: () => void) => (go(), 1));
      const used = vi.fn();
      ask(state({ written: true }, mine(1, { answer: "Because.", by: "ai" })), { id: "d1", used });
      expect(into).toHaveBeenCalledTimes(1);
      expect(used).toHaveBeenCalledTimes(1); // for once
      expect(document.activeElement?.textContent).toContain("Because.");
      ask(state({ written: true }, mine(1, care), mine(2, { ...care, answer: "I am here.", by: "staff" })), { id: "d1", used });
      expect(document.activeElement?.getAttribute("aria-label")).toBe(en.doubts.private.title); // whichever of them it was
    });

    it("keeps the question they just sent in view with what is said to it, but not while they write or look elsewhere", () => {
      const into = vi.fn();
      Element.prototype.scrollIntoView = into;
      let top = 500;
      const place = vi.spyOn(Element.prototype, "getBoundingClientRect").mockImplementation(() => ({ top, bottom: top + 80 }) as DOMRect);
      const panel = (s: ClassState, draft = "") =>
        show(<DoubtsPanel controller={controller(s)} teacherName="Riya" draft={{ text: draft, spoken: false }} setDraft={() => undefined} />);
      const before = [mine(1, { state: "held" }), mine(2, { state: "shown" })];
      const now = (...events: object[]) => state({ written: true }, ...before, ...events);
      panel(now()); // as after a reload: theirs, but not just sent
      expect(into).not.toHaveBeenCalled();
      panel(now(), "Question 3?");
      press(en.doubts.send);
      expect(calls.askDoubt).toHaveBeenCalledWith("Question 3?", false);
      panel(now());
      expect(into).not.toHaveBeenCalled();
      panel(now(mine(3, { state: "reading" })));
      expect(into).toHaveBeenCalledTimes(1);
      expect((into.mock.contexts[0] as Element).textContent).toContain("Question 3?");
      panel(now(mine(3, { answer: "Because.", by: "ai" })));
      expect(into).toHaveBeenCalledTimes(2);
      panel(now(mine(3, { answer: "Because.", by: "ai" }), mine(2, { answer: "Yes.", by: "staff", name: "Asha" }))); // not the one just sent
      panel(now(mine(3, { answer: "Because it falls.", by: "staff", name: "Asha" })), "And why");
      panel(now(mine(3, { answer: "Because it falls.", by: "staff", name: "Asha" })));
      top = 5_000;
      panel(now(mine(3, { answer: "Because it falls down.", by: "staff", name: "Asha" })));
      expect(into).toHaveBeenCalledTimes(2);
      panel(now(mine(3, { state: "care", text: "", say: "Call 112." }))); // another row, with numbers to call: wherever they are
      expect(into).toHaveBeenCalledTimes(3);
      expect((into.mock.contexts[2] as Element).textContent).toContain("Call 112.");
      place.mockRestore();
      // While they write in private nothing moves either.
      show(null);
      const both = (...events: object[]) => now(mine(7, care), ...events);
      panel(both(), "Question 6?");
      press(en.doubts.send);
      type("yes", 1);
      panel(both(mine(6, { state: "reading" })));
      expect(into).toHaveBeenCalledTimes(3);
      // One that did not arrive, sent again after a reload.
      show(null);
      const lost = now();
      ask({ ...lost, doubts: { ...lost.doubts, outgoing: { text: "Question 4?", spoken: false, leftAt: 1, id: null, ref: "k4", status: "not_taken" } } });
      expect(calls.readAnswer).toHaveBeenLastCalledWith("k4"); // that it did not arrive is on their screen
      press(en.retry);
      expect(calls.tryAgain).toHaveBeenCalledWith("k4");
      ask(now(mine(4, { state: "reading" })));
      expect(into).toHaveBeenCalledTimes(4);
    });
  });

  describe("to whoever runs the class", () => {
    const doubt = (id: number, over: Partial<DeskDoubt> = {}): DeskDoubt => ({
      id: `d${id}`, text: `Question ${id}?`, by: "Priya", votes: 0, state: "shown", spoken: false, to: 1, ...over,
    });
    const desk = (...doubts: DeskDoubt[]) => ({
      type: "desk", t: 6_000, doubts_open: doubts.length, doubts, hands: [], hands_up: 0, people: 12, staff: 1, questions_waiting: 0, step: { can_jump: true },
    });
    const answers = (over: Partial<AnswersEvent> = {}): AnswersEvent => ({
      type: "answers", t: 6_000, mode: "auto", able: true, n: 0, drafts: 0, unheard: false, items: [], chat: { n: 0, items: [] }, ...over,
    });
    const taken = (over: Partial<DeskTaken> = {}): DeskTaken => ({
      id: "d1", text: "Somebody hits me", by: "Priya Sharma", taken_by: "Asha", answer: "", name: "", to: 1, ...over,
    });
    const written = (over: Partial<WrittenAnswer> = {}): WrittenAnswer => ({
      id: "d1", text: "What is g?", by: "Priya", to: 1, answer: "It is 8.9.", who: "ai", name: null, part: "Gravity", corrected: false, ...over,
    });
    const done = {
      replyDoubt: vi.fn(), sendDrafts: vi.fn(), takeCare: vi.fn(), setAnswers: vi.fn(), setSuggest: vi.fn(), answerDoubt: vi.fn(), removeDoubt: vi.fn(),
    };
    const runs = { staff: true, assistant: true };
    let work: DeskWork;
    interface PanelProps {
      s: ClassState;
      assist?: Partial<ClassAssist>;
      heard?: boolean;
      look?: LookAt | null;
      /** The panel is on the screen. (On a phone it goes with its sheet.) */
      there?: boolean;
      meeting?: AiClassController["meeting"];
    }
    const Panel: React.FC<PanelProps> = ({ s, assist, heard = true, look = null, there = true, meeting }) => {
      const run = controller(s, { ...done, ...assist }, { heard, meeting });
      work = useDeskWork(run);
      return there ? <AssistantPanel controller={run} camera={camera} work={work} look={look} /> : null;
    };
    const panel = (s: ClassState, assist: Partial<ClassAssist> = {}, more: Partial<PanelProps> = {}) => show(<Panel s={s} assist={assist} {...more} />);
    const later = (ms: number) => act(() => void vi.advanceTimersByTime(ms));
    beforeEach(() => Object.values(done).forEach((call) => call.mockReset()));

    it("keeps a private message closed until it is opened, first of all, and has a person answer it", async () => {
      const secret = doubt(1, { text: "Somebody hits me", care: true, state: "held" });
      panel(state(runs, desk(secret, doubt(2)), answers()));
      expect(text()).toContain(en.assist.private.title);
      expect(text()).not.toContain("Somebody hits me");
      expect(text().indexOf(en.assist.private.title)).toBeLessThan(text().indexOf(en.assist.speak.title));
      press(en.notice.read);
      expect((await heldBy())?.querySelector("[aria-live]")?.textContent).toContain("Somebody hits me");
      expect(text()).not.toContain("Priya asked: Somebody");
      expect(text()).not.toContain("is not in the class now");
      press(en.assist.private.take);
      expect(done.takeCare).toHaveBeenCalledWith("d1");
      press(en.assist.doubts.reply);
      type("I am with you.");
      enter();
      expect(done.replyDoubt).not.toHaveBeenCalled(); // half a message must not go out
      press("Send to Priya");
      expect(done.replyDoubt).toHaveBeenCalledWith("d1", "I am with you.", undefined);
      expect(text()).toContain(en.assist.doubts.sending);
      panel(state(runs, desk(doubt(2)), answers())); // it is not on the desk any more: that is no answer to what they sent
      expect(text()).toContain(en.assist.doubts.sending);
      expect(text()).not.toContain(en.assist.doubts.gone);
      panel(state(runs, desk({ ...secret, left: true }), answers()));
      expect(text()).toContain("Priya is not in the class now. They see your reply only if they come back before the class ends.");
    });

    it("keeps private messages out of the count of questions, and says nothing of 'none' while one waits", () => {
      const secret = doubt(1, { text: "Somebody hits me", care: true, state: "held" });
      panel(state(runs, desk(secret), answers()));
      expect(text()).not.toContain(`${en.assist.doubts.title} (`);
      expect(text()).not.toContain(en.assist.doubts.empty);
      panel(state(runs, desk(secret), answers({ n: 1, items: [written()] })));
      expect(text()).not.toContain(en.assist.doubts.settled);
      panel(state(runs, desk(secret, doubt(2)), answers()));
      expect(text()).toContain(`${en.assist.doubts.title} (1)`);
      // Of many only the first are listed: the teacher says how many there are of each.
      panel(state(runs, { ...desk(secret, doubt(2)), doubts_open: 30, private_open: 23 }, answers()));
      expect(text()).toContain(`${en.assist.doubts.title} (7)`);
    });

    it("has a private message at hand after somebody has seen to it, with the way to write more", async () => {
      const s = (...messages: DeskTaken[]) => state(runs, { ...desk(), taken: messages }, answers());
      panel(s(taken()));
      expect(text()).toContain(en.assist.doubts.empty); // it waits for nobody
      expect(text()).not.toContain("is taking care of it"); // folded
      press("Private messages taken care of (1)");
      expect(text()).toContain("Asha is taking care of it.");
      expect(text()).not.toContain("Somebody hits me");
      press(en.notice.read);
      expect((await heldBy())?.querySelector("[aria-live]")?.textContent).toContain("Somebody hits me");
      expect(text()).toContain("Priya Sharma wrote this");
      press(en.assist.doubts.reply);
      type("I am with you.");
      press("Send to Priya Sharma");
      expect(done.replyDoubt).toHaveBeenCalledWith("d1", "I am with you.", undefined);
      panel(s(taken({ answer: "I am with you.", name: "Asha", left: true })));
      expect(text()).not.toContain(en.assist.doubts.sending);
      for (const said of ["Asha answered", "I am with you.", "Priya Sharma is not in the class now."]) expect(text()).toContain(said);
      press(en.assist.doubts.change);
      expect(areas()[0].value).toBe("I am with you."); // the new one takes its place, and says all of it
      const sharing = { floor: "mine" as const, publishing: { mic: true, camera: false, screen: true, problem: null } };
      panel(s(taken({ answer: "I am with you.", name: "Asha" })), sharing);
      for (const secret of ["Somebody hits me", "I am with you"]) expect(text()).not.toContain(secret);
      expect(areas()).toHaveLength(0);
      show(null);
      panel(s(taken({ to: 0 })));
      press("Private messages taken care of (1)");
      press(en.notice.read);
      expect(text()).toContain(en.assist.private.noReply);
      expect(button(en.assist.doubts.reply)).toBeUndefined();
    });

    it("leaves a private message open for whoever has just said they take care of it", () => {
      const earlier = taken({ id: "d5", text: "I am scared", taken_by: "Omar" });
      panel(state(runs, { ...desk(doubt(1, { text: "Somebody hits me", care: true, state: "held" })), taken: [earlier] }, answers()));
      expect(text()).not.toContain("Omar is taking care of it.");
      press(en.notice.read);
      press(en.assist.private.take);
      panel(state(runs, { ...desk(), taken: [taken(), earlier] }, answers()));
      expect(text()).toContain("Asha is taking care of it.");
      expect(text()).toContain("Somebody hits me");
      expect(text()).not.toContain("I am scared");
      expect(button(en.assist.doubts.reply)).toBeDefined();
    });

    it("never has a private message on a screen that everyone sees", () => {
      const secret = doubt(1, { text: "Somebody hits me", care: true, state: "held", to: undefined });
      const s = state(runs, desk(secret), answers());
      const sharing = { floor: "mine" as const, publishing: { mic: true, camera: false, screen: true, problem: null } };
      panel(s);
      press(en.notice.read);
      expect(text()).toContain(en.assist.private.noReply); // their app could not show one
      expect(button(en.assist.doubts.reply)).toBeUndefined();
      panel(s, sharing);
      expect(text()).not.toContain("Somebody hits me");
      expect(text()).toContain(en.assist.private.sharing);
      const onLook = vi.fn();
      const open = vi.fn();
      const strips = (assist: Partial<ClassAssist>, opened: string[]) =>
        show(<NoticeStrips controller={controller(s, assist)} work={{ ...work, opened, open }} onLook={onLook} />);
      strips({}, []);
      expect(text()).toContain(en.notice.private);
      press(en.notice.read); // one tap to its words, not two
      expect([open.mock.calls, onLook.mock.calls]).toEqual([[["d1"]], [["d1"]]]);
      strips(sharing, []);
      expect(text()).not.toContain(en.notice.private);
      strips({}, ["d1"]);
      expect(text()).not.toContain(en.notice.private);
    });

    it("lets them write an answer, and holds the row still while they do, even when somebody else was quicker", () => {
      panel(state(runs, desk(doubt(1), doubt(2)), answers()));
      press(en.assist.doubts.reply, 1);
      type("Because of gravity.");
      // The first is voted up and the second is answered meanwhile: what is written stays, and where it was.
      panel(state(runs, desk(doubt(3, { votes: 5 }), doubt(1)), answers()));
      const at = [1, 2, 3].map((n) => text().indexOf(`Question ${n}?`));
      expect(at).toEqual([...at].sort((a, b) => a - b));
      expect(at[0]).toBeGreaterThan(0);
      expect(text()).toContain(en.assist.doubts.gone);
      expect(areas()[0].value).toBe("Because of gravity.");
      enter();
      expect(done.replyDoubt).toHaveBeenCalledWith("d2", "Because of gravity.", undefined);
      // Sent is not arrived: it stays until the class has it, and nobody is told that it was dealt with.
      expect(text()).toContain(`Because of gravity.${en.assist.doubts.sending}`);
      expect(text()).not.toContain(en.assist.doubts.gone);
      const theirs = written({ id: "d2", text: "Question 2?", answer: "Because of gravity.", who: "staff", name: "Asha" });
      panel(state(runs, desk(doubt(1)), answers({ n: 1, items: [{ ...theirs, answer: "Because.", name: "Omar" }] })));
      expect(text()).toContain(en.assist.doubts.sending); // somebody else's
      panel(state(runs, desk(doubt(1)), answers({ n: 1, items: [theirs] })));
      expect(text()).not.toContain("Question 2?");
    });

    it("gives a reply back when it was refused, and when nothing is heard of it", () => {
      const s = state(runs, desk(doubt(1), doubt(2)), answers());
      panel(s);
      press(en.assist.doubts.reply);
      type("It falls.");
      press("Send to 1 learner");
      expect(areas()).toHaveLength(0);
      const refuse = (id: string) =>
        classReducer(s, { type: "event", event: { type: "control_refused", t: 6_100, action: "reply_doubt", reason: "no_reply", doubt_id: id } as ClassEvent, at: 6_100 });
      panel(refuse("d2")); // another one
      expect(text()).toContain(en.assist.doubts.sending);
      const refused = refuse("d1");
      panel(refused);
      expect(box.querySelector('li [role="alert"]')?.textContent).toBe(en.assist.refused.no_reply);
      expect(text().split(en.assist.refused.no_reply)).toHaveLength(2); // there, and not above as well
      expect(areas()[0].value).toBe("It falls.");
      expect(document.activeElement).not.toBe(areas()[0]); // they may be writing somewhere else by now
      press("Send to 1 learner"); // the answer to the first try is not the answer to this one
      const news = classReducer(refused, { type: "event", event: desk(doubt(1)) as unknown as ClassEvent, at: 6_200 });
      panel(news);
      expect(text()).toContain(en.assist.doubts.sending);
      later(7_900);
      expect(text()).toContain(en.assist.doubts.sending);
      panel(news, {}, { heard: false }); // the class moves to another server, or their line is gone: it is still on its way
      later(20_000);
      expect(text()).toContain(en.assist.doubts.sending);
      panel(news);
      later(8_100);
      expect(text()).toContain(en.assist.doubts.unsure);
      expect(areas()[0].value).toBe("It falls.");
      type("It falls down.");
      expect(done.replyDoubt).toHaveBeenCalledTimes(2);
      type("  ");
      enter();
      expect(done.replyDoubt).toHaveBeenCalledTimes(2);
      press(en.assist.doubts.cancel);
      expect(areas()).toHaveLength(0);
    });

    it("goes on under the question that the one being answered was joined to", () => {
      panel(state(runs, desk(doubt(1), doubt(2)), answers()));
      press(en.assist.doubts.reply, 1);
      type("Both fall.");
      panel(state(runs, desk(doubt(1, { votes: 1, to: 2, was: ["d2"] })), answers()));
      expect(areas()[0].value).toBe("Both fall.");
      expect(text()).not.toContain("Question 2?");
      later(1_000);
      press("Send to 2 learners");
      expect(done.replyDoubt).toHaveBeenCalledWith("d1", "Both fall.", "all");
    });

    it("keeps the words begun on each of two questions that become one", () => {
      const begun = (...others: DeskDoubt[]) => {
        show(null);
        panel(state(runs, desk(doubt(1), doubt(2), ...others), answers()));
        press(en.assist.doubts.reply);
        type("Of the first.");
        press(en.assist.doubts.reply);
        type("Of the second.", 1);
      };
      begun();
      panel(state(runs, desk(doubt(1, { votes: 1, to: 2, was: ["d2"] })), answers()));
      expect(areas().map((area) => area.value)).toEqual(["Of the first.", "Of the second."]);
      later(1_000);
      press("Send to 2 learners", 1); // both go to the two who asked it
      expect(done.replyDoubt).toHaveBeenCalledWith("d2", "Of the second.", "all");
      begun(doubt(3)); // and when both of them join a third
      panel(state(runs, desk(doubt(3, { votes: 2, to: 3, was: ["d1", "d2"] })), answers()));
      expect(areas().map((area) => area.value).sort()).toEqual(["Of the first.", "Of the second."]);
      expect(text().match(/Send to 3 learners/g)).toHaveLength(2);
    });

    it("sends nothing that was for one learner alone to the one whose question that has joined", () => {
      vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
      const again = { state: "held", again: true, before: "It falls.", to: 1 } as const;
      const tick = () => box.querySelector<HTMLElement>('[role="checkbox"]');
      for (const there of [false, true]) {
        for (const joined of [doubt(1, { to: 3, was: ["d2"] }), doubt(1, { ...again, others: 2, was: ["d2"] })]) {
          show(null);
          panel(state(runs, desk(doubt(1), doubt(2, { ...again, others: 1 })), answers()));
          if (there) press(en.assist.doubts.reply); // something is being written about that one too
          press(en.assist.doubts.reply, there ? 0 : 1);
          type("You missed two classes.", there ? 1 : 0);
          for (const goes of ["Send to 2 learners", "Send to 1 learner"]) {
            act(() => tick()!.click());
            expect(button(goes)).toBeDefined();
          }
          done.replyDoubt.mockReset();
          panel(state(runs, desk(joined), answers()));
          later(1_000);
          const at = areas().findIndex((area) => area.value !== "");
          enter(at);
          expect(done.replyDoubt).toHaveBeenLastCalledWith(there ? "d2" : "d1", "You missed two classes.", "all");
        }
      }
    });

    it("knows that a reply arrived when its question had joined another one by then", () => {
      panel(state(runs, desk(doubt(1), doubt(2)), answers()));
      press(en.assist.doubts.reply, 1);
      type("Both fall.");
      press("Send to 1 learner");
      const theirs = written({ was: ["d2"], who: "staff", name: "Asha", answer: "Both fall." });
      panel(state(runs, desk(), answers({ n: 1, items: [theirs] })));
      expect(text()).not.toContain(en.assist.doubts.sending);
      expect(text()).not.toContain("Question 2?");
    });

    it("keeps what was changed in a reply since it was sent, when that one turns out to have arrived", () => {
      panel(state(runs, desk(doubt(1)), answers()));
      press(en.assist.doubts.reply);
      type("It falls.");
      press("Send to 1 learner");
      later(8_100);
      expect(text()).toContain(en.assist.doubts.unsure);
      type("It falls faster and faster.");
      panel(state(runs, desk(), answers({ n: 1, items: [written({ who: "staff", name: "Asha", answer: "It falls." })] })));
      expect(text()).not.toContain(en.assist.doubts.unsure);
      expect(areas().map((area) => area.value)).toEqual(["It falls faster and faster."]);
    });

    it("takes what was begun along when the question turns out to be a private message", () => {
      const asked = doubt(1, { text: "Somebody hits me" });
      const begin = (answered = false) => {
        show(null);
        panel(answered ? state(runs, desk(), answers({ n: 1, items: [written({ text: asked.text })] })) : state(runs, desk(asked), answers()));
        if (answered) press("Answered in writing (1)");
        press(answered ? en.assist.doubts.correct : en.assist.doubts.reply);
        type("I am with you.");
      };
      const opened = () => {
        // Neither the question nor what was begun is on the screen before they ask for it.
        for (const secret of ["Somebody hits me", "I am with you."]) expect(text()).not.toContain(secret);
        expect(areas()).toHaveLength(0);
        press(en.notice.read);
        expect(areas().map((area) => area.value)).toEqual(["I am with you."]);
        expect(document.activeElement?.tagName).not.toBe("TEXTAREA"); // they asked to read
        press("Send to Priya Sharma");
        expect(done.replyDoubt).toHaveBeenLastCalledWith("d1", "I am with you.", undefined);
      };
      for (const answered of [false, true]) {
        begin(answered);
        panel(state(runs, desk({ ...asked, by: "Priya Sharma", care: true, state: "held" }), answers()));
        expect(text()).toContain(en.assist.private.title);
        opened();
        begin(answered); // somebody else has seen to it by the time they are told
        panel(state(runs, { ...desk(), taken: [taken()] }, answers()));
        expect(text()).toContain("Asha is taking care of it.");
        opened();
      }
      expect(done.replyDoubt).toHaveBeenCalledTimes(4);
      // One that had joined it is of another learner: what was written to them does not go there.
      show(null);
      panel(state(runs, desk(doubt(1), doubt(2)), answers()));
      press(en.assist.doubts.reply, 1);
      type("Both fall.");
      panel(state(runs, desk(doubt(1, { by: "Priya Sharma", care: true, state: "held", was: ["d2"] })), answers()));
      press(en.notice.read);
      expect(button("Send to Priya Sharma")).toBeUndefined();
      expect([areas().map((area) => area.value), text().includes("Question 2?")]).toEqual([["Both fall."], true]);
    });

    it("takes a reply for arrived only word for word: a sign or a point makes another answer of it", () => {
      const has = (answer: string) => state(runs, desk(), answers({ n: 1, items: [written({ who: "staff", name: "Asha", answer })] }));
      const again = (before: string) => state(runs, desk(doubt(1, { again: true, before, state: "held" })), answers());
      const others = [["x is 5.", "x is -5."], ["It is 98 m/s.", "It is 9.8 m/s."], ["It is 5 MA.", "It is 5 mA."], ["It is 5.", "It is 5%."],
        ["It is 10 5 J.", "It is 105 J."], ["In ms\u207b\u00b9.", "In m s\u207b\u00b9."], ["\u0915\u094d\u0937", "\u0915\u094d\u200d\u0937"]];
      for (const [wrong, right] of others) {
        for (const [now, open] of [[has, en.assist.doubts.change], [again, en.assist.doubts.reply]] as const) {
          show(null);
          panel(now(wrong));
          if (now === has) press("Answered in writing (1)");
          press(open);
          type(right);
          press("Send to 1 learner");
          expect(text()).toContain(right + en.assist.doubts.sending);
          later(8_100);
          expect(text()).toContain(en.assist.doubts.unsure);
          expect(areas().map((area) => area.value)).toEqual([right]);
          press("Send to 1 learner");
          panel(now(right));
          expect(text()).not.toContain(en.assist.doubts.sending);
          expect(areas()).toHaveLength(0);
        }
      }
      // Changed since it was sent, and the first one arrived after all: what they made of it is still to be sent.
      show(null);
      panel(state(runs, desk(doubt(1)), answers()));
      press(en.assist.doubts.reply);
      type("x is 5.");
      press("Send to 1 learner");
      later(8_100);
      type("x is -5.");
      panel(has("x is 5."));
      expect(areas().map((area) => area.value)).toEqual(["x is -5."]);
      expect(text()).not.toContain(en.assist.doubts.unsure);
      // She tidies its spaces, and takes out what nobody can see.
      type("It\u200b  falls.\nDown. ");
      press("Send to 1 learner");
      expect(text()).toContain(en.assist.doubts.sending);
      panel(has("It falls. Down."));
      expect(text()).not.toContain(en.assist.doubts.sending);
    });

    it("sends the same words to the others who asked, and knows when they have them too", () => {
      vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
      const has = (over: Partial<WrittenAnswer>) =>
        state(runs, desk(), answers({ n: 1, items: [written({ who: "staff", name: "Asha", answer: "It is 9.8.", ...over })] }));
      const tick = () => act(() => box.querySelector<HTMLElement>('[role="checkbox"]')!.click());
      panel(has({ others: 3 }));
      press("Answered in writing (1)");
      press(en.assist.doubts.change);
      tick();
      press("Send to 4 learners");
      expect(done.replyDoubt).toHaveBeenLastCalledWith("d1", "It is 9.8.", "all");
      expect(text()).toContain(en.assist.doubts.sending);
      panel(has({ others: 3, to: 1 }));
      expect(text()).toContain(en.assist.doubts.sending); // the one learner has it since before
      panel(has({ to: 4 }));
      expect(text()).not.toContain(en.assist.doubts.sending);
      expect(areas()).toHaveLength(0);
      // Sent to the one learner alone it has arrived, though the others are without it.
      const toOne = (right: string) => {
        panel(has({ others: 3, to: 1 }));
        press(en.assist.doubts.change);
        type(right);
        press("Send to 1 learner");
        expect(text()).toContain(en.assist.doubts.sending);
      };
      toOne("It is 9.81.");
      panel(has({ others: 3, to: 1, answer: "It is 9.81." }));
      expect(areas()).toHaveLength(0);
      expect(text()).not.toContain(en.assist.doubts.sending);
      // Meant for them too since it was sent: that is not sent yet.
      toOne("It is 9.82.");
      later(8_100);
      tick();
      panel(has({ others: 3, to: 1, answer: "It is 9.82." }));
      expect(areas().map((area) => area.value)).toEqual(["It is 9.82."]);
      press("Send to 4 learners");
      expect(done.replyDoubt).toHaveBeenLastCalledWith("d1", "It is 9.82.", "all");
      // What the one learner had until then is no sign of it, also when that is "still not clear" to them.
      for (const [who, open] of [["staff", en.assist.doubts.change], ["ai", en.assist.doubts.correct]] as const) {
        const again = (before: string) => state(runs, desk(doubt(1, { again: true, before, state: "held", others: 3 })), answers());
        for (const before of [true, false]) {
          show(null);
          panel(has({ who, others: 3, to: 1 }));
          press("Answered in writing (1)");
          press(open);
          tick();
          if (before) panel(again("It is 9.8."));
          press("Send to 4 learners");
          if (!before) panel(again("It is 9.8."));
          expect(text()).toContain(en.assist.doubts.sending);
          later(8_100);
          expect(text()).toContain(en.assist.doubts.unsure);
          press("Send to 4 learners");
          panel(has({ to: 4 }));
          expect(text()).not.toContain(en.assist.doubts.sending);
          expect(areas()).toHaveLength(0);
        }
      }
    });

    it("does not call a sign alone the same as any other sign", () => {
      const theirs = written({ answer: "...", who: "staff", name: "Omar" });
      panel(state(runs, desk(doubt(1)), answers()));
      press(en.assist.doubts.reply);
      type("👍");
      press("Send to 1 learner");
      panel(state(runs, desk(doubt(2)), answers({ n: 1, items: [theirs] })));
      expect(text()).toContain(en.assist.doubts.sending);
      panel(state(runs, desk(doubt(2)), answers({ n: 1, items: [{ ...theirs, answer: "👍", name: "Asha" }] })));
      expect(text()).not.toContain(en.assist.doubts.sending);
    });

    it("has a correction go on where its question is when that turns out to be still not clear, for all it was begun for", () => {
      vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
      const again = doubt(1, { again: true, before: "It is 8.9.", state: "held", others: 3 });
      panel(state(runs, desk(), answers({ n: 1, items: [written({ to: 4 })] })));
      press("Answered in writing (1)");
      press(en.assist.doubts.correct);
      type("It is 9.8.");
      expect(button("Send to 4 learners")).toBeDefined();
      panel(state(runs, desk(again), answers()));
      expect(areas().map((area) => area.value)).toEqual(["It is 9.8."]);
      expect(areas()[0].closest("li")!.textContent).toContain(en.assist.doubts.again);
      press("Send to 4 learners");
      expect(done.replyDoubt).toHaveBeenCalledWith("d1", "It is 9.8.", "all");
      // It has arrived, and was read: that it is not clear to somebody again is the answer to it.
      panel(state(runs, desk({ ...again, before: "It is 9.8." }), answers()));
      expect(text()).not.toContain(en.assist.doubts.sending);
      expect(areas()).toHaveLength(0);
    });

    it("opens a folded list by itself when what was written there is here again", () => {
      const s = state(runs, { ...desk(), taken: [taken()] }, answers({ n: 1, items: [written({ id: "d2" })] }));
      panel(s);
      press("Answered in writing (1)");
      press(en.assist.doubts.correct);
      type("It is 9.8.");
      press("Send to 1 learner");
      press("Answered in writing (1)"); // folded: they go on with the class
      expect(text()).not.toContain("It is 9.8.");
      later(8_100);
      expect(text()).toContain(en.assist.doubts.unsure);
      expect(areas().map((area) => area.value)).toEqual(["It is 9.8."]);
      // The same of a private message, when the teacher says that it could not be sent.
      press("Private messages taken care of (1)");
      press(en.notice.read);
      press(en.assist.doubts.reply);
      type("I am here.");
      press("Send to Priya Sharma");
      press("Private messages taken care of (1)");
      expect(text()).not.toContain("I am here.");
      panel(run(s, { type: "event", event: { type: "control_refused", t: 5_900, action: "reply_doubt", reason: "no_reply", doubt_id: "d1" }, at: 6_000 }));
      expect(text()).toContain(en.assist.refused.no_reply);
      expect(text()).toContain("I am here.");
    });

    it("leaves a list folded when there is less to see to in it than before", () => {
      const other = written({ id: "d2", text: "And on the moon?" });
      panel(state(runs, desk(), answers({ n: 2, items: [written(), other] })));
      press("Answered in writing (2)");
      press(en.assist.doubts.correct);
      type("It is 9.8.");
      press("Send to 1 learner");
      press(en.assist.doubts.correct);
      press("Answered in writing (2)");
      expect(text()).not.toContain("And on the moon?");
      panel(state(runs, desk(), answers({ n: 2, items: [written({ who: "staff", name: "Asha", answer: "It is 9.8." }), other] }))); // that one has arrived
      expect(text()).not.toContain("And on the moon?");
    });

    it("tells above the class that a reply is here again, until that has been on their screen", () => {
      const onLook = vi.fn();
      const s = state(runs, desk(doubt(1)), answers());
      // On a phone the panel is behind its sheet.
      const Class: React.FC<{ there: boolean; now?: ClassState; meeting?: PanelProps["meeting"] }> = ({ there, now = s, meeting }) => (
        <>
          <Panel s={now} there={there} meeting={meeting} />
          <NoticeStrips controller={controller(now, done)} work={work} onLook={onLook} />
        </>
      );
      show(<Class there />);
      press(en.assist.doubts.reply);
      type("It falls.");
      press("Send to 1 learner");
      show(<Class there={false} />);
      later(7_000);
      expect(text()).toBe(""); // it is still on its way
      later(1_100);
      show(<Class there={false} />);
      later(1_300);
      expect(text()).toContain(en.notice.replyBack);
      press(en.notice.show);
      expect(onLook).toHaveBeenCalledWith("d1");
      show(<Class there meeting={{ mic: false, sharing: false, visible: false, main: false, lent: false, closable: false, hand: null, backdrop: null }} />); // not seen behind a closed panel in a meeting
      show(<Class there={false} />);
      later(1_300);
      expect(text()).toContain(en.notice.replyBack);
      show(<Class there />); // here it is seen
      expect(text()).toContain(en.assist.doubts.unsure);
      show(<Class there={false} />);
      later(1_300);
      expect(text()).not.toContain(en.notice.replyBack);
      // Sent again, and the teacher says that it could not be sent.
      show(<Class there />);
      press("Send to 1 learner");
      const refused = run(s, { type: "event", event: { type: "control_refused", t: 6_100, action: "reply_doubt", reason: "no_reply", doubt_id: "d1" }, at: 6_100 });
      for (const at of [0, 1_300]) {
        show(<Class there={false} now={refused} />);
        later(at);
      }
      expect(text()).toContain(en.notice.replyBack);
    });

    it("opens the list that holds what they were sent to", () => {
      const s = state(runs, { ...desk(), taken: [taken()] }, answers({ n: 1, items: [written({ id: "d2" })] }));
      panel(s);
      for (const said of ["Asha is taking care of it.", "It is 8.9."]) expect(text()).not.toContain(said);
      panel(s, {}, { look: { id: "d1", used: () => undefined } });
      expect(text()).toContain("Asha is taking care of it.");
      expect(text()).not.toContain("It is 8.9.");
      panel(s, {}, { look: { id: "d2", used: () => undefined } });
      expect(text()).toContain("It is 8.9.");
      // Folded or open, it is as they left it when they come back to the panel.
      press("Private messages taken care of (1)");
      panel(s, {}, { there: false });
      panel(s);
      expect(text()).toContain("It is 8.9.");
      expect(text()).not.toContain("Asha is taking care of it.");
    });

    it("leaves the keyboard where it was: at the row whose button went away, or at the list when the row did", async () => {
      const s = state(runs, desk(doubt(1), doubt(2)), answers());
      panel(s);
      button(en.assist.doubts.remove).focus();
      press(en.assist.doubts.remove);
      expect((await heldBy())?.textContent).toBe(en.assist.doubts.remove); // nothing has changed yet
      panel(state(runs, desk(doubt(2)), answers()));
      const list = await heldBy();
      expect(list?.getAttribute("tabindex")).toBe("-1");
      expect(list?.textContent).toContain("Question 2?");
      // The box went as it was sent: the row has it.
      press(en.assist.doubts.reply);
      expect((await heldBy())?.tagName).toBe("TEXTAREA");
      type("It falls.");
      press("Send to 1 learner");
      const row = await heldBy();
      expect([row?.tagName, row?.textContent?.includes(en.assist.doubts.sending)]).toEqual(["LI", true]);
      // Whoever has gone on to something else by then is left there.
      const elsewhere = document.body.appendChild(document.createElement("input"));
      elsewhere.focus();
      panel(state(runs, desk(), answers()));
      expect(await heldBy()).toBe(elsewhere);
      elsewhere.remove();
    });

    it("has the keyboard at a box as it begins, and leaves it to whoever takes it from there", async () => {
      const joined = doubt(1, { votes: 1, to: 2, was: ["d2"] });
      const three = state(runs, desk(doubt(1), doubt(2), doubt(3)), answers());
      panel(three);
      press(en.assist.doubts.reply, 1);
      expect(await heldBy()).toBe(areas()[0]);
      // Its question joins another one: the box moves there, and the keyboard with it.
      panel(state(runs, desk(joined, doubt(3)), answers()));
      expect(areas()[0].closest("li")!.textContent).toContain("Question 1?");
      expect(await heldBy()).toBe(areas()[0]);
      // They are at another box by then: that one keeps it.
      show(null);
      panel(three);
      press(en.assist.doubts.reply, 1);
      press(en.assist.doubts.reply, 1);
      expect(await heldBy()).toBe(areas()[1]);
      panel(state(runs, desk(joined, doubt(3)), answers()));
      expect(areas()).toHaveLength(2);
      expect(await heldBy()).toBe(areas()[1]);
      // ... or somewhere else on the page.
      const elsewhere = document.body.appendChild(document.createElement("input"));
      elsewhere.focus();
      panel(state(runs, desk(joined, doubt(3, { votes: 2 })), answers()));
      expect(await heldBy()).toBe(elsewhere);
      // ... also when they have moved on while the box was moving.
      act(() => work.write({ ...work.writing.d1, keys: "keep" }));
      expect(document.activeElement).toBe(elsewhere);
      expect(work.writing.d1.keys).toBeUndefined();
      elsewhere.remove();
    });

    it("has the keyboard at a box for once, however often that comes back to the screen", async () => {
      const s = state(runs, desk(doubt(1), doubt(2)), answers());
      const joined = state(runs, desk(doubt(2, { votes: 1, to: 2, was: ["d1"] })), answers());
      panel(s);
      press(en.assist.doubts.reply);
      expect(await heldBy()).toBe(areas()[0]);
      // On a phone they close the sheet to look at the class, and open it again for something else.
      panel(s, {}, { there: false });
      panel(s);
      expect(areas()).toHaveLength(1);
      expect(await heldBy()).toBeNull();
      // Its question joins another one while they are not at the box, or it is not there: they are not taken to it.
      panel(joined);
      expect(areas()[0].closest("li")!.textContent).toContain("Question 2?");
      expect(await heldBy()).toBeNull();
      show(null);
      panel(s);
      press(en.assist.doubts.reply);
      panel(s, {}, { there: false });
      panel(joined, {}, { there: false });
      panel(joined);
      expect(areas()[0].closest("li")!.textContent).toContain("Question 2?");
      expect(await heldBy()).toBeNull();
    });

    it("does not say 'dealt with' of a question that is only further down a long list", () => {
      const long = { ...desk(doubt(1)), doubts_open: 25 };
      panel(state(runs, desk(doubt(1), doubt(2)), answers()));
      press(en.assist.doubts.reply, 1);
      panel(state(runs, long, answers()));
      expect(text()).toContain(en.assist.doubts.further);
      expect(text()).not.toContain(en.assist.doubts.gone);
      panel(state(runs, long, answers({ n: 1, items: [written({ id: "d2" })] })));
      expect(text()).toContain(en.assist.doubts.gone);
      // It is the private messages of which there are too many to list: every question is there, and this one is not.
      panel(state(runs, { ...long, private_open: 24 }, answers()));
      expect(text()).toContain(en.assist.doubts.gone);
    });

    it("sends together only the drafts that are on the screen, and not the one being changed", () => {
      panel(state(runs, desk(...[1, 2, 3, 4, 5].map((id) => doubt(id, { draft: `Because ${id}.` }))), answers({ mode: "draft", drafts: 5 })));
      press("Send these 3 drafts");
      expect(done.sendDrafts).toHaveBeenLastCalledWith(["d1", "d2", "d3"]);
      press(en.assist.doubts.edit);
      press("Send these 2 drafts");
      expect(done.sendDrafts).toHaveBeenLastCalledWith(["d2", "d3"]);
      press("Show all (5)");
      press("Send these 4 drafts");
      expect(done.sendDrafts).toHaveBeenLastCalledWith(["d2", "d3", "d4", "d5"]);
    });

    it("sends a better answer to the others who asked only when told to", () => {
      vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
      panel(state(runs, desk(doubt(1, { again: true, before: "It is 8.9.", state: "held", others: 2 })), answers()));
      press(en.assist.doubts.reply);
      type("It is 9.8.");
      expect(text()).toContain("Also send it to the 2 others who asked");
      expect(button("Send to 1 learner")).toBeDefined();
      act(() => box.querySelector<HTMLElement>('[role="checkbox"]')!.click());
      press("Send to 3 learners");
      expect(done.replyDoubt).toHaveBeenCalledWith("d1", "It is 9.8.", "all");
    });

    it("tells the class whom each reply is for, as its button does", () => {
      vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
      const sends = (s: ClassState, open: string, count: number, whom: "all" | "one" | undefined, then?: () => void) => {
        show(null);
        panel(s);
        if (s.answers?.items.length) press("Answered in writing (1)");
        press(open);
        type("Stay on after class.");
        then?.();
        press(count === 1 ? "Send to 1 learner" : `Send to ${count} learners`);
        expect(done.replyDoubt).toHaveBeenLastCalledWith("d1", "Stay on after class.", whom);
      };
      const { reply, correct } = en.assist.doubts;
      const again = state(runs, desk(doubt(1, { again: true, before: "It is 8.9.", state: "held", others: 3 })), answers());
      const has = (over: Partial<WrittenAnswer>) => state(runs, desk(), answers({ n: 1, items: [written(over)] }));
      const tick = () => act(() => box.querySelector<HTMLElement>('[role="checkbox"]')!.click());
      sends(state(runs, desk(doubt(1)), answers()), reply, 1, undefined);
      // It may be "still not clear" to one of the four by the time this arrives: it is for all of them.
      sends(state(runs, desk(doubt(1, { to: 4 })), answers()), reply, 4, "all");
      sends(has({ to: 4 }), correct, 4, "all");
      sends(again, reply, 4, "all", tick);
      // For one alone it may be personal. It stays so when somebody has answered all four meanwhile, and nobody was told yet, or was.
      sends(again, reply, 1, "one");
      sends(has({ others: 3 }), correct, 1, "one");
      const answered = has({ to: 4, who: "staff", name: "Omar", answer: "It is 9.8." });
      for (const [from, open] of [[again, reply], [has({ others: 3 }), correct]] as const) {
        sends(from, open, 1, "one", () => panel(answered));
        expect(text()).toContain("Stay on after class.");
        // They may still send it to all of them, if they say so.
        sends(from, open, 4, "all", () => (panel(answered), tick()));
      }
      // By the keyboard as well.
      show(null);
      panel(again);
      press(reply);
      type("Only for you.");
      enter();
      expect(done.replyDoubt).toHaveBeenLastCalledWith("d1", "Only for you.", "one");
    });

    it("leaves what was begun for all of them for all of them when it is still not clear to one", () => {
      vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
      const box4 = () => [button("Send to 4 learners") !== undefined, box.querySelector('[role="checkbox"]')?.getAttribute("aria-checked")];
      // The AI teacher explains it to that one once more, or it is back on the desk.
      const explained = state(runs, desk(), answers({ n: 1, items: [written({ answer: "Think of a stone.", others: 3 })] }));
      const back = state(runs, desk(doubt(1, { again: true, before: "It is 8.9.", state: "held", others: 3 })), answers());
      for (const [from, open, then] of [
        [state(runs, desk(), answers({ n: 1, items: [written({ to: 4 })] })), en.assist.doubts.correct, explained],
        [state(runs, desk(doubt(1, { to: 4 })), answers()), en.assist.doubts.reply, back],
      ] as const) {
        show(null);
        panel(from);
        if (then === explained) press("Answered in writing (1)");
        press(open);
        type("It is 9.8.");
        panel(then);
        expect(box4()).toEqual([true, "true"]);
        act(() => box.querySelector<HTMLElement>('[role="checkbox"]')!.click());
        panel({ ...then, desk: { ...then.desk! } });
        expect(box4()).toEqual([false, "false"]); // they said otherwise
        expect(button("Send to 1 learner")).toBeDefined();
      }
      // One was all who had asked it when this was begun.
      show(null);
      panel(state(runs, desk(doubt(1)), answers()));
      press(en.assist.doubts.reply);
      type("It is 9.8.");
      panel(back);
      expect(box4()).toEqual([false, "false"]);
    });

    it("says how many get it as the question stands, also when that has left the desk", () => {
      const has = (over: Partial<WrittenAnswer>) =>
        state(runs, desk(), answers({ n: 1, items: [written({ to: 3, who: "staff", name: "Omar", answer: "It is 9.8.", ...over })] }));
      for (const [gone, count] of [
        [state(runs, desk(), answers()), 3], // it was answered aloud
        [has({}), 3],
        [has({ to: 5 }), 5], // two more have asked it since, and have that answer
        [has({ id: "d7", was: ["d1"], to: 4 }), 4], // it had joined another one
      ] as const) {
        show(null);
        panel(state(runs, desk(doubt(1)), answers()));
        press(en.assist.doubts.reply);
        type("It is 9.81.");
        expect(button("Send to 1 learner")).toBeDefined();
        panel(state(runs, desk(doubt(1, { to: 3 })), answers()));
        panel(gone);
        expect(text()).toContain(en.assist.doubts.gone);
        later(1_000);
        press(`Send to ${count} learners`);
        expect(done.replyDoubt).toHaveBeenLastCalledWith("d1", "It is 9.81.", "all");
      }
      // So does one that is being put right, when newer answers have taken its place in the list.
      show(null);
      panel(has({}));
      press("Answered in writing (1)");
      press(en.assist.doubts.change);
      panel(has({ to: 5 }));
      panel(state(runs, desk(), answers({ n: 2, items: [written({ id: "d9" })] })));
      expect(button("Send to 5 learners")).toBeDefined();
    });

    it("keeps what is for one learner alone with that one, in a box that was there before, and at the answer all of them got", () => {
      vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
      const ticked = () => box.querySelector('[role="checkbox"]')?.getAttribute("aria-checked");
      const tick = () => act(() => box.querySelector<HTMLElement>('[role="checkbox"]')!.click());
      const on = (over: Partial<DeskDoubt>) => state(runs, desk(doubt(1, over)), answers());
      const again = on({ again: true, before: "It is 8.9.", state: "held", others: 2 });
      const omar = state(runs, desk(), answers({ n: 1, items: [written({ to: 3, who: "staff", name: "Omar", answer: "It is 9.8." })] }));
      const alone = () => {
        expect(ticked()).toBe("false");
        press("Send to 1 learner");
        expect(done.replyDoubt).toHaveBeenLastCalledWith("d1", "Stay on after class.", "one");
      };
      for (const began of [1, 3]) {
        show(null);
        panel(on({ to: began }));
        press(en.assist.doubts.reply);
        panel(on({ to: 3 }));
        panel(omar);
        panel(again);
        expect(ticked()).toBe("true"); // it was for three until now
        tick();
        type("Stay on after class.");
        panel(omar); // he answers all three once more
        expect(text()).toContain(en.assist.doubts.again); // what they are writing about, as it stood last
        alone();
      }
      for (const forAll of [false, true]) {
        show(null);
        panel(again);
        press(en.assist.doubts.reply);
        type("Stay on after class.");
        if (forAll) tick();
        // The AI teacher has explained it to that one once more, or Omar has answered all three.
        panel(forAll ? state(runs, desk(), answers({ n: 1, items: [written({ others: 2 })] })) : omar);
        press("Answered in writing (1)");
        press(forAll ? en.assist.doubts.correct : en.assist.doubts.change);
        expect(areas().map((area) => area.value)).toEqual(["Stay on after class."]);
        if (forAll) expect([ticked(), button("Send to 3 learners") !== undefined]).toEqual(["true", true]);
        else alone();
      }
      // One more has asked it since.
      show(null);
      panel(again);
      press(en.assist.doubts.reply);
      type("Stay on after class.");
      panel(state(runs, desk(), answers({ n: 1, items: [written({ others: 3 })] })));
      expect(text()).toContain("Also send it to the 3 others who asked");
      alone();
      // Nothing was begun about it: her answer, for whoever has it.
      show(null);
      panel(omar);
      press("Answered in writing (1)");
      press(en.assist.doubts.change);
      expect([areas()[0].value, ticked(), button("Send to 3 learners") !== undefined]).toEqual(["It is 9.8.", undefined, true]);
    });

    it("reaches whoever asked the question that has joined one that is still not clear", () => {
      vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
      const again = state(runs, desk(doubt(1, { again: true, before: "It is 8.9.", state: "held", others: 3, was: ["d2"] })), answers());
      const boxes = () => [...box.querySelectorAll('form [type="submit"]')].map((b) => b.textContent?.trim());
      panel(state(runs, desk(doubt(1), doubt(2)), answers()));
      press(en.assist.doubts.reply, 1);
      type("Both fall.");
      panel(again); // whoever asked the second is one of the three others now
      expect(boxes()).toEqual(["Send to 4 learners"]);
      const tick = () => act(() => box.querySelector<HTMLElement>('[role="checkbox"]')!.click());
      const says = () => [box.querySelector('[role="checkbox"]')?.getAttribute("aria-checked"), text().includes(en.assist.doubts.more)];
      expect(says()).toEqual(["true", true]);
      tick();
      expect(says()).toEqual(["false", false]);
      tick(); // now they say so themselves
      expect(says()).toEqual(["true", false]);
      // Something was begun about the first as well: that is for its author.
      show(null);
      panel(state(runs, desk(doubt(1), doubt(2)), answers()));
      press(en.assist.doubts.reply);
      type("Of the first.");
      press(en.assist.doubts.reply);
      type("Of the second.", 1);
      panel(again);
      expect(boxes()).toEqual(["Send to 1 learner", "Send to 4 learners"]);
      // From the second nobody can be written to alone: to the class it is the question of whoever asked the first.
      expect(box.querySelectorAll('[role="checkbox"]')).toHaveLength(1);
      later(1_000);
      press("Send to 4 learners");
      expect(done.replyDoubt).toHaveBeenLastCalledWith("d2", "Of the second.", "all");
      // Nor when the first was answered by then.
      show(null);
      panel(state(runs, desk(doubt(1), doubt(2)), answers()));
      press(en.assist.doubts.reply, 1);
      type("Both fall.");
      panel(state(runs, desk(), answers({ n: 1, items: [written({ others: 3, was: ["d2"] })] })));
      expect([boxes(), box.querySelector('[role="checkbox"]')]).toEqual([["Send to 4 learners"], null]);
    });

    it("tells whoever writes to one learner when it goes to more, and takes a press for the one as that", () => {
      const asked = (to: number) => state(runs, desk(doubt(1, { to })), answers());
      const says = () => [en.assist.doubts.more, en.assist.refused.more].map((words) => text().split(words).length - 1);
      panel(asked(1));
      press(en.assist.doubts.reply);
      type("You missed two classes.");
      expect(says()).toEqual([0, 0]);
      panel(asked(3));
      expect(says()).toEqual([1, 0]);
      later(900);
      enter(); // the number on the button had only just changed
      expect(done.replyDoubt).not.toHaveBeenCalled();
      expect([says(), areas()[0].value]).toEqual([[0, 1], "You missed two classes."]);
      later(150);
      enter(); // the second half of a double press, or a key held down
      expect(done.replyDoubt).not.toHaveBeenCalled();
      later(1_000);
      enter();
      expect(done.replyDoubt).toHaveBeenCalledWith("d1", "You missed two classes.", "all");
      // Begun for two it was never for one alone.
      show(null);
      panel(asked(2));
      press(en.assist.doubts.reply);
      type("Both fall.");
      panel(asked(3));
      expect(says()).toEqual([0, 0]);
      enter();
      expect(done.replyDoubt).toHaveBeenLastCalledWith("d1", "Both fall.", "all");
      // It is for the one again (the class went back a few seconds, and has lost those votes): it is said no more, and nothing is held.
      show(null);
      panel(asked(1));
      press(en.assist.doubts.reply);
      type("You missed three classes.");
      panel(asked(3));
      panel(asked(1));
      expect(says()).toEqual([0, 0]);
      enter();
      expect(done.replyDoubt).toHaveBeenLastCalledWith("d1", "You missed three classes.", undefined);
    });

    it("never shows a button for several without saying so beside what was begun for one", async () => {
      // As the page draws it: told by a store, to somebody who is speaking to the class, and with a pause in which they can press.
      const assist = { floor: "mine", publishing: { mic: true, camera: false, screen: false, problem: null } } as Partial<ClassAssist>;
      let now = state(runs, desk(doubt(1)), answers());
      let tell = () => {};
      const subscribe = (changed: () => void) => {
        tell = changed;
        return () => {};
      };
      const Live = () => <Panel s={useSyncExternalStore(subscribe, () => now)} assist={assist} />;
      show(<Live />);
      press(en.assist.doubts.reply);
      type("You missed two classes.");
      const seen: string[] = [];
      const env = globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean };
      env.IS_REACT_ACT_ENVIRONMENT = false;
      try {
        now = state(runs, desk(doubt(1, { to: 3 })), answers());
        tell();
        for (let i = 0; i < 30; i += 1) {
          await Promise.resolve();
          seen.push(`${box.querySelector('form [type="submit"]')?.textContent}${text().includes(en.assist.doubts.more) ? ", said" : ""}`);
        }
      } finally {
        env.IS_REACT_ACT_ENVIRONMENT = true;
      }
      expect(seen.at(-1)).toBe("Send to 3 learners, said");
      expect(seen).not.toContain("Send to 3 learners");
    });

    it("still says that it goes to more after somebody else has answered it, and it is taken up again there", () => {
      panel(state(runs, desk(doubt(1)), answers()));
      press(en.assist.doubts.reply);
      type("You missed two classes.");
      const theirs = written({ to: 3, who: "staff", name: "Omar", answer: "It is 9.8." });
      panel(state(runs, desk(), answers({ n: 1, items: [theirs] })));
      later(5_000);
      press("Answered in writing (1)");
      press(en.assist.doubts.change);
      expect(areas().map((area) => area.value)).toEqual(["You missed two classes."]);
      expect(button("Send to 3 learners")).toBeDefined();
      expect(text()).toContain(en.assist.doubts.more);
      // And the other way round: it was begun there, and is back on the desk.
      show(null);
      panel(state(runs, desk(), answers({ n: 1, items: [written()] })));
      press("Answered in writing (1)");
      press(en.assist.doubts.correct);
      type("You missed two classes.");
      panel(state(runs, desk(), answers({ n: 1, items: [written({ to: 3 })] })));
      panel(state(runs, desk(doubt(1, { to: 3 })), answers()));
      later(5_000);
      press(en.assist.doubts.reply);
      expect(areas().map((area) => area.value)).toEqual(["You missed two classes."]);
      expect(text()).toContain(en.assist.doubts.more);
    });

    it("does not take the refusal of an earlier press, for one learner, for that of what was sent to all of them since", () => {
      const more = (s: ClassState, reason = "more") =>
        classReducer(s, { type: "event", event: { type: "control_refused", t: 6_100, action: "reply_doubt", reason, doubt_id: "d1", to: 3 } as ClassEvent, at: 6_100 });
      const now = state(runs, desk(doubt(1, { to: 3 })), answers());
      const again = () => {
        show(null);
        done.replyDoubt.mockReset();
        panel(state(runs, desk(doubt(1)), answers()));
        press(en.assist.doubts.reply);
        type("Both fall.");
        press("Send to 1 learner");
        later(8_100); // a slow line: no word of it
        panel(now);
        later(1_100);
        press("Send to 3 learners");
        expect(done.replyDoubt.mock.calls.map(([, , whom]) => whom)).toEqual([undefined, "all"]);
      };
      again();
      panel(more(now));
      expect(text()).toContain(en.assist.doubts.sending);
      expect(text()).not.toContain(en.assist.refused.more);
      panel(state(runs, desk(), answers({ n: 1, items: [written({ to: 3, who: "staff", name: "Asha", answer: "Both fall." })] })));
      expect(work.writing).toEqual({});
      again();
      panel(more(now, "no_reply")); // any other refusal is about both
      expect(text()).toContain(en.assist.refused.no_reply);
    });

    it("gives back what was written to one learner when others have asked it by then, and says how many", () => {
      const refused = (s: ClassState) =>
        classReducer(s, { type: "event", event: { type: "control_refused", t: 6_100, action: "reply_doubt", reason: "more", doubt_id: "d1", to: 3 } as ClassEvent, at: 6_100 });
      for (const [since, id] of [
        [desk(doubt(1, { to: 3 }), doubt(2)), "d1"],
        [desk(doubt(2)), "d1"], // it was answered aloud, and is on no list
        [desk(doubt(2, { to: 3, was: ["d1"] })), "d2"], // it has joined another one
      ] as const) {
        show(null);
        panel(state(runs, desk(doubt(1), doubt(2)), answers()));
        press(en.assist.doubts.reply);
        type("You missed two classes.");
        press("Send to 1 learner");
        expect(done.replyDoubt).toHaveBeenLastCalledWith("d1", "You missed two classes.", undefined);
        panel(refused(state(runs, since, answers())));
        expect(box.querySelector('li [role="alert"]')?.textContent).toBe(en.assist.refused.more);
        expect(text().split(en.assist.refused.more)).toHaveLength(2); // there, and not above as well
        expect(areas().map((area) => area.value)).toEqual(["You missed two classes."]);
        done.replyDoubt.mockReset();
        press("Send to 3 learners"); // the same press once more, before anybody could read it
        expect(done.replyDoubt).not.toHaveBeenCalled();
        later(1_000);
        press("Send to 3 learners"); // they say that it is for all of them
        expect(done.replyDoubt).toHaveBeenLastCalledWith(id, "You missed two classes.", "all");
      }
      show(null);
      panel(refused(state(runs, desk(doubt(1)), answers()))); // nothing is being written: it is said all the same
      expect(text()).toContain(en.assist.refused.more);
    });

    it("leaves a reply that went to one learner with that one, whoever has asked it and was answered while it was on its way", () => {
      vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
      const omar = { to: 3, who: "staff", name: "Omar", answer: "It is 9.8." } as const;
      const sent = () => {
        show(null);
        panel(state(runs, desk(doubt(1)), answers()));
        press(en.assist.doubts.reply);
        type("You missed two classes.");
        press("Send to 1 learner");
        panel(state(runs, desk(doubt(1, { to: 3 })), answers()));
        panel(state(runs, desk(), answers({ n: 1, items: [written(omar)] })));
        panel(state(runs, desk(doubt(1, { again: true, before: omar.answer, state: "held", others: 2 })), answers()));
        expect(text()).toContain(en.assist.doubts.sending);
      };
      sent();
      panel(state(runs, desk(), answers({ n: 1, items: [written({ who: "staff", name: "Asha", answer: "You missed two classes.", others: 2 })] })));
      expect(work.writing).toEqual({}); // it has arrived, and nothing is left to send to the others
      sent();
      later(8_100);
      expect(text()).toContain(en.assist.doubts.unsure);
      expect(box.querySelector('[role="checkbox"]')?.getAttribute("aria-checked")).toBe("false");
      press("Send to 1 learner");
      expect(done.replyDoubt).toHaveBeenLastCalledWith("d1", "You missed two classes.", "one");
    });

    it("loses nothing that was written when the class goes back a few seconds with the server it was on", () => {
      vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
      const words = () => areas().map((area) => area.value).sort();
      const tick = () => act(() => box.querySelector<HTMLElement>('[role="checkbox"]')!.click());
      // The second had its answer, and that is put right just now; then neither has one, and they are one question.
      panel(state(runs, desk(doubt(1)), answers({ n: 1, items: [written({ id: "d2" })] })));
      press(en.assist.doubts.reply);
      type("Of the first.");
      press("Answered in writing (1)");
      press(en.assist.doubts.correct);
      type("Of the second.", 1);
      const both = { to: 2, who: "staff", name: "Omar", answer: "Both fall.", was: ["d2"] } as const;
      for (const [s, buttons] of [
        [state(runs, desk(doubt(1, { to: 2, was: ["d2"] })), answers()), null],
        [state(runs, desk(), answers({ n: 1, items: [written({ ...both, was: ["d2"] })] })), ["Send to 2 learners", "Send to 2 learners"]],
        [state(runs, desk(doubt(1, { again: true, before: both.answer, state: "held", others: 1, was: ["d2"] })), answers()), ["Send to 2 learners", "Send to 2 learners"]],
      ] as const) {
        panel(s);
        expect(words()).toEqual(["Of the first.", "Of the second."]);
        if (buttons) expect([...box.querySelectorAll('form [type="submit"]')].map((b) => b.textContent?.trim())).toEqual(buttons);
      }
      // It was ticked for the others as well, and nobody knows of them any more: gone to the one who is left, it is done with.
      show(null);
      panel(state(runs, desk(doubt(1, { again: true, before: "It is 8.9.", state: "held", others: 2 })), answers()));
      press(en.assist.doubts.reply);
      type("It is 9.8.");
      tick();
      panel(state(runs, desk(doubt(1)), answers()));
      press("Send to 1 learner");
      panel(state(runs, desk(), answers({ n: 1, items: [written({ who: "staff", name: "Asha", answer: "It is 9.8." })] })));
      expect(work.writing).toEqual({});
      // What was for one learner alone stays so, also when it is taken up again on the desk.
      show(null);
      panel(state(runs, desk(), answers({ n: 1, items: [written({ others: 2 })] })));
      press("Answered in writing (1)");
      press(en.assist.doubts.correct);
      type("You missed two classes.");
      panel(state(runs, desk(doubt(1, { to: 3 })), answers()));
      press(en.assist.doubts.reply);
      expect(words()).toEqual(["You missed two classes."]);
      press("Send to 1 learner");
      expect(done.replyDoubt).toHaveBeenLastCalledWith("d1", "You missed two classes.", "one");
    });

    it("is done with a reply that was meant for all, and went to the one whose question turned private", () => {
      vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
      const has = (over: Partial<DeskTaken> = {}) => state(runs, { ...desk(), taken: [taken(over)] }, answers());
      for (const turned of [state(runs, desk(doubt(1, { by: "Priya Sharma", care: true, state: "held" })), answers()), has()]) {
        show(null);
        panel(state(runs, desk(doubt(1, { state: "held", again: true, before: "It falls.", others: 2 })), answers()));
        press(en.assist.doubts.reply);
        type("I am with you.");
        act(() => box.querySelector<HTMLElement>('[role="checkbox"]')!.click());
        expect(button("Send to 3 learners")).toBeDefined();
        panel(turned);
        press(en.notice.read);
        press("Send to Priya Sharma");
        expect(done.replyDoubt).toHaveBeenLastCalledWith("d1", "I am with you.", undefined);
        panel(has({ answer: "I am with you.", name: "Asha" }));
        expect(areas()).toHaveLength(0);
        expect(work.writing).toEqual({});
      }
    });

    it("keeps the keyboard with the reply it was in when that moves to another row", () => {
      const at = () => (document.activeElement as HTMLTextAreaElement).value;
      const joined = state(runs, desk(doubt(1, { to: 2, was: ["d2"] }), doubt(3)), answers());
      for (const place of ["textarea", '[type="submit"]', '[type="button"]']) {
        show(null);
        panel(state(runs, desk(doubt(1), doubt(2), doubt(3)), answers()));
        press(en.assist.doubts.reply, 1);
        type("Both fall.");
        box.querySelector<HTMLElement>(`form ${place}`)!.focus();
        panel(joined);
        if (place === "textarea") {
          expect(at()).toBe("Both fall.");
          continue;
        }
        // That button is gone with its row. In the box, an Enter meant for "Cancel" would send what they wrote.
        expect(document.activeElement?.tagName).toBe("LI");
        expect(document.activeElement?.textContent).toContain("Question 1?");
        expect(areas()[0].value).toBe("Both fall.");
        expect(work.writing.d1.keys).toBeUndefined();
      }
      // Two of them move at once: it stays with the one they were at.
      show(null);
      panel(state(runs, desk(doubt(1), doubt(2), doubt(3)), answers()));
      press(en.assist.doubts.reply);
      type("Of the first.");
      press(en.assist.doubts.reply);
      type("Of the second.", 1);
      areas()[1].focus();
      panel(state(runs, desk(doubt(4, { was: ["d1"] }), doubt(5, { was: ["d2"] })), answers()));
      expect(areas().map((area) => area.value)).toEqual(["Of the first.", "Of the second."]);
      expect(at()).toBe("Of the second.");
      // They are at something else: no box takes it from there.
      button(en.assist.answers.draft).focus();
      panel(state(runs, desk(doubt(6, { was: ["d4"] }), doubt(5)), answers()));
      expect(areas()).toHaveLength(2);
      expect(document.activeElement?.textContent).toBe(en.assist.answers.draft);
    });

    it("has one box for a question that is in both lists, and loses nothing that was begun", () => {
      panel(state(runs, desk(), answers({ n: 1, items: [written()] })));
      press("Answered in writing (1)");
      press(en.assist.doubts.correct);
      type("It is 9.8.");
      panel(state(runs, desk(doubt(1, { again: true, before: "It is 8.9.", state: "held" })), answers({ n: 1, items: [written()] })));
      expect(areas().map((area) => area.value)).toEqual(["It is 9.8."]);
      expect(areas()[0].closest("li")!.textContent).toContain(en.assist.doubts.again);
      expect(button("Send to 1 learner")).toBeDefined();
    });

    it("offers a written answer only where it can be shown, a draft to send or change, and the answer that was not clear", () => {
      panel(state(runs, desk(
        doubt(1, { to: undefined, state: "waiting" }), doubt(2, { draft: "It is 9.8.", part: "Gravity", to: 3 }), doubt(3, { again: true, before: "It falls.", state: "held" }),
      ), answers({ mode: "draft", drafts: 2 })));
      expect([...box.querySelectorAll("button")].filter((b) => b.textContent?.trim() === en.assist.doubts.reply)).toHaveLength(1);
      expect(text()).toContain(en.assist.doubts.waiting);
      expect(text()).toContain("It is 9.8.");
      expect(text()).toContain("From: Gravity");
      expect(text()).toContain(`${en.assist.doubts.again}It falls.`);
      press("Send to 3 learners");
      expect(done.replyDoubt).toHaveBeenCalledWith("d2", "It is 9.8.", "all");
      panel(state(runs, desk(doubt(1, { to: undefined, state: "waiting" }), doubt(2, { draft: "It is 9.8.", to: 1 })), answers({ mode: "draft", drafts: 1 })));
      press("Send to 1 learner"); // as she wrote it, and for whoever has asked it by the time it arrives
      expect(done.replyDoubt).toHaveBeenLastCalledWith("d2", "It is 9.8.", "all");
      press(en.assist.doubts.edit);
      expect(areas()[0].value).toBe("It is 9.8.");
      press(en.assist.doubts.markAnswered);
      expect(done.answerDoubt).toHaveBeenCalledWith("d1");
    });

    it("has every answer the AI teacher gave to look at and put right, and says how she takes part", () => {
      const item = written();
      const chat = { n: 2, items: [{ id: "d8", text: "Good morning", by: "Amit" }] };
      const theirs = written({ id: "d2", who: "staff", name: "Asha" });
      panel(state(runs, desk(), answers({ n: 2, items: [{ ...theirs, waits: true }, { ...theirs, id: "d3", corrected: true }] })));
      press("Answered in writing (2)");
      for (const said of ["Asha answered", "Corrected by Asha"]) expect(text()).toContain(said);
      expect(text().split(en.assist.doubts.waits)).toHaveLength(2); // of the first alone
      expect(text()).not.toContain("your teacher"); // that is said to learners
      show(null);
      panel(state(runs, desk(), answers({ n: 1, items: [item], chat })));
      expect(text()).toContain(en.assist.doubts.settled);
      expect(text()).not.toContain("It is 8.9.");
      press("Answered in writing (1)");
      expect(text()).toContain("Riya (AI)");
      press(en.assist.doubts.correct);
      type("It is 9.8.");
      press("Send to 1 learner");
      expect(done.replyDoubt).toHaveBeenCalledWith("d1", "It is 9.8.", undefined);
      press("Short messages (2)");
      expect(text()).toContain("Good morning");
      expect(text()).toContain(en.assist.answers.autoHint);
      press(en.assist.answers.draft);
      expect(done.setAnswers).toHaveBeenCalledWith("draft");
    });

    it("says when she cannot hear who is teaching, and offers to let her listen where that is possible", () => {
      const s = state(runs, desk(), answers({ unheard: true }));
      const mine = { floor: "mine" as const, suggest: { available: true, on: false, problem: null } };
      panel(s, mine);
      expect(text()).toContain(en.assist.answers.unheard);
      press(en.assist.answers.listen);
      expect(done.setSuggest).toHaveBeenCalledWith(true);
      panel(s); // somebody else is teaching
      expect(text()).toContain(en.assist.answers.unheard);
      expect(button(en.assist.answers.listen)).toBeUndefined();
      panel(s, { ...mine, suggest: { ...mine.suggest, on: true } }); // she is about to
      expect(text()).not.toContain(en.assist.answers.unheard);
    });

    it("beside a class a person teaches in a meeting, puts asking the class on top and folds away what is set once", () => {
      const MEET = { mic: true, sharing: false, visible: true, main: false, lent: false, closable: false, hand: null, backdrop: null };
      const people = [{ identity: "u_7", name: "Bela Rao", here: true, now: null, hand: false, answered: 2, correct: 1, points: 100 }];
      const s = state({ ...runs, led: true }, desk(), answers({}), { type: "roster", t: 6_000, here: 1, left: 0, people });
      const listens = { suggest: { available: true, on: false, problem: null } };
      panel(s, listens, { meeting: MEET });
      // First what they do in class...
      expect(text().indexOf(en.meet.askClass)).toBeLessThan(text().indexOf(en.assist.doubts.title));
      // ...and nothing that is set once, or seldom looked at, until it is asked for.
      for (const folded of [en.assist.answers.title, en.assist.suggest.switch, "Bela Rao", en.assist.ask.open]) expect(text()).not.toContain(folded);
      press(en.meet.settings);
      for (const set of [en.assist.answers.title, en.assist.suggest.switch]) expect(text()).toContain(set);
      press(en.assist.answers.draft);
      expect(done.setAnswers).toHaveBeenCalledWith("draft");
      press(en.assist.roster.title);
      expect(text()).toContain("Bela Rao");
      // While people watch their shared screen, the opened list still names nobody.
      panel(s, listens, { meeting: { ...MEET, sharing: true } });
      expect(text()).not.toContain("Bela Rao");
      expect(text()).toContain(en.meet.sharingNames);
      // Once she listens, her suggestions have their own place again.
      panel(s, { suggest: { available: true, on: true, problem: null } }, { meeting: MEET });
      expect(text()).toContain(en.assist.suggest.title);
      // Her own class is beside the meeting too once somebody has taken it over: the same order, and the lesson's buttons stay.
      panel(state(runs, desk(), answers({})), { ...listens, floor: "mine" }, { meeting: MEET });
      expect(text().indexOf(en.meet.askClass)).toBeLessThan(text().indexOf(en.assist.doubts.title));
      expect(text()).not.toContain(en.assist.ask.open);
      expect(text().indexOf(en.meet.settings)).toBeLessThan(text().indexOf(en.assist.answers.title)); // still open from before, and in its fold
      for (const kept of [en.assist.pause, en.meet.settings]) expect(text()).toContain(kept);
      // The same class on our own screen keeps everything open.
      panel(s, listens);
      for (const open of [en.assist.answers.title, en.assist.ask.open, "Bela Rao"]) expect(text()).toContain(open);
    });

    it("works with a server that knows nothing of written answers", () => {
      const old = desk(...[1, 2, 3, 4].map((id) => doubt(id, { to: undefined })));
      panel(state(runs, old));
      expect(text()).not.toContain(en.assist.answers.title);
      expect(button(en.assist.doubts.reply)).toBeUndefined();
      expect(text()).not.toContain("Question 4?");
      press("Show all (4)");
      expect(text()).toContain("Question 4?");
      press(en.assist.doubts.remove, 3);
      expect(done.removeDoubt).toHaveBeenCalledWith("d4");
    });
  });

  describe("after the class", () => {
    const summary = (over: Partial<ClassSummary>): ClassSummary => ({ state: "ended", started_at_ms: 0, ended_at_ms: 600_000, learners: [], ...over });
    const card = (s: ClassSummary) =>
      show(<ClassSummaryCard controller={controller(state({}), {}, { summary: s, summaryStatus: "ready", retry: () => undefined })} />);
    const asked = { by_name: "Priya", votes: 0, answered: false };

    it("shows no name and no result while whoever reads it shares their screen in the meeting, which goes on", () => {
      const learners = [{ user_id: "u1", name: "Bela Rao", result: null }];
      const at = (sharing: boolean) =>
        show(<ClassSummaryCard controller={controller(state({}), {}, {
          summary: summary({ learners, doubts: [{ ...asked, id: "1", text: "Kept one", held: true }] }), summaryStatus: "ready", retry: () => undefined,
          meeting: { mic: false, sharing, visible: true, main: false, lent: false },
        })} />);
      at(false);
      for (const known of ["Bela Rao", "Kept one", "Priya"]) expect(text()).toContain(known);
      at(true);
      for (const secret of ["Bela Rao", "Kept one", "Priya"]) expect(text()).not.toContain(secret);
      expect(text()).toContain(en.meet.sharingNames);
    });

    it("puts private messages first, for those who may read them, and the open questions with what was not clear", async () => {
      const message = { id: "p1", text: "Somebody hits me", by_name: "Amit", answer: null, answer_name: null, care_by: null };
      card(summary({
        private: { n: 1, items: [message] },
        doubts: [
          { ...asked, id: "1", text: "Kept one", held: true }, { ...asked, id: "2", text: "But why?", held: true, again: 2, answer: "It falls." },
          { ...asked, id: "3", text: "Seen by all", again: 0 }, { ...asked, id: "4", text: "What is g?", answered: true, answer: "9.8", answer_by: "ai" },
          { ...asked, id: "5", text: "And on the moon?", answered: true, answer: "1.6", answer_by: "staff", answer_name: "Asha", again: 0 },
        ],
      }));
      expect(text()).not.toMatch(/Priya asked0/); // a bare nought from the server
      // Its words only once they are asked for: this page may be on a projector.
      for (const secret of ["Somebody hits me", "Amit"]) expect(text()).not.toContain(secret);
      expect(text().indexOf(en.summary.private.open)).toBeLessThan(text().indexOf(en.summary.length));
      press(en.notice.read);
      expect((await heldBy())?.querySelector("[aria-live]")?.textContent).toBe("Somebody hits meAmit wrote this");
      for (const said of [en.summary.private.open, en.summary.kept, "Still not clear after this answer: It falls.", "Seen by all", "Riya (AI)9.8", "Asha answered1.6"]) {
        expect(text()).toContain(said);
      }
      expect(text()).not.toContain(en.summary.openNone);
      card(summary({ private: { n: 2, items: null }, doubts: [] }));
      expect(text()).toContain("2 private messages from learners");
      expect(text()).toContain(en.summary.private.hidden);
      show(null);
      card(summary({ private: { n: 2, items: [{ ...message, care_by: "Asha" }, { ...message, id: "p2", answer: "Call me.", answer_name: "Omar", care_by: "Asha" }] } }));
      expect(text()).toContain("Asha is taking care of it.");
      expect(text()).toContain("Omar replied.");
      expect(text()).not.toContain(en.summary.private.open);
      expect(text()).not.toContain("Call me.");
      press(en.notice.read, 1);
      expect(text()).toContain("Omar replied: Call me.");
    });

    it("keeps what a learner in trouble was told on the page the class ends on, until they put it away", () => {
      const say = "The people who run this class can read it. Call 112.";
      const s = state({}, { type: "my_doubt", t: 5_600, id: "d1", text: "", state: "care", say, answer: "I am here.", by: "staff", name: "Asha" });
      const page = (over: Partial<ClassState>, role = "learner") =>
        show(<EndReport controller={controller({ ...s, ...over }, {}, { reportStatus: "loading", door: null, role, myName: "Priya", summaryStatus: "none" })} onExit={() => undefined} />);
      const ended = { podium: [], reason: "completed", given: true } as never;
      page({ ended });
      for (const said of [say, "I am here."]) expect(text()).toContain(said);
      expect(areas()).toHaveLength(0); // nobody is there to read more
      press(en.doubts.private.close);
      expect(calls.closeAnswer).toHaveBeenCalledWith("d1");
      page({ ended: { podium: [], reason: "cancelled", given: false } as never });
      expect(text()).toContain(say);
      page({ ended }, "assistant");
      expect(text()).not.toContain(say);
      const aside = { text: "yes", spoken: false, leftAt: 1, id: null, ref: "k1", about: "d1", status: "not_taken" } as const;
      page({ ended, doubts: { ...s.doubts, own: [], aside } });
      expect(text()).toContain(en.doubts.private.notTaken);
      expect(button(en.retry)).toBeUndefined(); // there is nobody to send it to
    });

    it("says on that page that what they wrote last did not arrive, unless they were told so, and never what it was", () => {
      const page = (s: ClassState, role = "learner", reportStatus = "ready") =>
        show(<EndReport controller={controller(s, {}, { reportStatus, door: null, role, myName: "Priya", summaryStatus: "none" })} onExit={() => undefined} />);
      const lost = () => text().includes(en.end.notSent);
      const over = { type: "over", reason: "completed", at: 9_000 } as const;
      const left = { type: "doubt_left", ref: "k1", at: 8_100 } as const;
      const typed = run(state({ written: true }), { type: "doubt", text: "Somebody  hits me", ref: "k1", at: 8_000 });
      page(run(typed, over)); // it was never sent
      expect(lost()).toBe(true);
      expect(text()).not.toContain("hits me");
      page(run(typed, over), "assistant");
      expect(lost()).toBe(false);
      const sent = run(typed, left, over);
      page(sent);
      expect(lost()).toBe(false); // it may still arrive
      const silent = run(sent, { type: "tick", at: 15_000 });
      page(silent, "learner", "loading"); // their report will say whether it arrived
      expect(lost()).toBe(false);
      for (const none of ["missing", "error"]) {
        page(silent, "learner", none);
        expect(lost()).toBe(true);
      }
      // It is in their report: it had arrived.
      const asked = { text: "somebody hits me", answered: false, answer: null, by: null, name: null, part: null };
      const report = (...all: object[]) =>
        ({ type: "report", at: 16_000, report: { state: "ended", podium: [], result: { points: 0, rank: 1, of: 1, correct: 0, answered: 0, questions: 0, best_streak: 0, weak: [], present_ms: 1, joined_ms: null }, asked: all } }) as unknown as Parameters<typeof classReducer>[1];
      page(run(silent, report({ ...asked, text: "What is g?" })));
      expect(lost()).toBe(true);
      page(run(silent, report({ ...asked, text: "What is g?" }, asked)));
      expect(lost()).toBe(false);
      // They saw that in the class, and had the way to send it again.
      page(run(typed, left, { type: "tick", at: 15_000 }, { type: "answer_read", id: "k1", at: 15_100 }, { ...over, at: 16_000 }));
      expect(lost()).toBe(false);
      page(run(typed, { type: "event", event: { type: "my_doubt", t: 8_200, id: "d1", text: "Somebody hits me", state: "reading", mine: true, answer: null, by: null, ref: "k1" } as ClassEvent, at: 8_200 }, over));
      expect(lost()).toBe(false);
    });

    it("opens it there with a tap, and leaves the keyboard where that was", async () => {
      const s = state({ my_questions: [{ id: "d1", text: "", state: "care", say: "Call 112.", folded: true }] });
      const page = (now: ClassState) =>
        show(<EndReport controller={controller({ ...now, ended: { podium: [], reason: "completed", given: true } as never }, {}, { reportStatus: "loading", door: null, role: "learner", myName: "Priya", summaryStatus: "none" })} onExit={() => undefined} />);
      page(s);
      expect(text()).not.toContain("Call 112.");
      press(en.notice.read);
      page(run(s, { type: "private_opened", at: 6_100 }));
      expect(text()).toContain("Call 112.");
      expect((await heldBy())?.getAttribute("aria-label")).toBe(en.doubts.private.title);
      press(en.doubts.private.close);
      page(run(s, { type: "answer_closed", id: "d1", at: 6_200 }));
      expect((await heldBy())?.tagName).toBe("MAIN");
    });

    it("copies nothing that was kept from the class", async () => {
      const writeText = vi.fn(async () => undefined);
      vi.stubGlobal("navigator", { clipboard: { writeText } });
      card(summary({
        private: { n: 1, items: [{ id: "p1", text: "Somebody hits me", by_name: "Amit", answer: null, answer_name: null, care_by: null }] },
        doubts: [{ ...asked, id: "1", text: "Kept one", held: true }, { ...asked, id: "3", text: "Seen by all" }],
      }));
      await act(async () => button(en.summary.copy)!.click());
      const copied = (writeText.mock.calls as unknown as string[][])[0][0];
      expect(copied).toContain("Seen by all");
      for (const secret of ["Somebody", "Amit", "Kept one"]) expect(copied).not.toContain(secret);
    });

    it("gives a learner what they asked to read again, with the answers", () => {
      const result = { points: 0, rank: 1, of: 1, correct: 0, answered: 0, questions: 2, best_streak: 0, weak: [], present_ms: 1, joined_ms: null };
      const none = { name: null, part: null };
      const s: ClassState = {
        ...state({}), ended: { podium: [], reason: "completed", given: true } as never,
        report: { ...result, asked: [
          { text: "What is g?", answered: true, answer: "9.8", by: "ai", ...none }, { text: "And here?", answered: true, answer: null, by: null, ...none },
          { text: "Why?", answered: false, answer: null, by: null, ...none }, { text: "On the moon?", answered: false, answer: "1.6", by: "ai", ...none },
        ] },
      };
      show(<EndReport controller={controller(s, {}, { reportStatus: "ready", door: null, role: "learner", myName: "Priya", summaryStatus: "none" })} onExit={() => undefined} />);
      for (const said of [en.end.asked, "What is g?", "Riya (AI)9.8", `And here?${en.doubts.own.aloud}`, `Why?${en.end.askedOpen}`]) expect(text()).toContain(said);
      expect(text()).toContain(`On the moon?Riya (AI)1.6${en.end.askedAgain}`);
    });
  });
});

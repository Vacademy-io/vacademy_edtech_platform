// @vitest-environment jsdom
import { act } from "react";
import i18n from "i18next";
import { createRoot, type Root } from "react-dom/client";
import { initReactI18next } from "react-i18next";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import { classReducer, initialClassState, type ClassState } from "@/lib/ai-class/class-state";
import { NO_ASSIST, NO_SPEAKER_VIEW, NO_TURN, type AiClassController } from "@/lib/ai-class/controller";
import type { ClassEvent, SnapshotEvent } from "@/lib/ai-class/protocol";
import en from "@/locales/en/aiClass.json";

import { LiveClass } from "./LiveClass";
import { useInHand } from "./use-in-hand";
import type { OwnCamera } from "./use-own-camera";

// The board draws with a canvas, which this browser stand-in does not have.
vi.mock("./ClassStage", () => ({
  ClassStage: ({ flat, sheet }: { flat?: boolean; sheet?: boolean }) => <div>{sheet ? "the sheet" : "the board"}{flat && " in a strip"}</div>,
}));

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

const snapshot = (over: Partial<SnapshotEvent>): SnapshotEvent => ({
  type: "snapshot", t: 5_000, server_ms: 5_000, seq: 10, phase: "teaching",
  progress: { topic_index: 0, topic_count: 1, topic_title: "Speed", done: 0, total: 2, percent: 0 },
  starts_at_ms: 1_000, class: { id: "c", title: "Speed", teacher_name: "Riya", language: "en" },
  board: { topic_id: "t1", ops: [] }, caption: null, round: null, reveal: null,
  you: { points: 0, streak: 0, rank: 1, of: 1, correct: 0, answered: 0 },
  leaderboard: [], doubts: [], my_doubts: [], my_questions: [], people: 12, hand: false, staff: false, paused: false, handover: false, ...over,
});
const after = (s: ClassState, event: object): ClassState => classReducer(s, { type: "event", event: event as ClassEvent, at: 6_000 });
const state = (over: Partial<SnapshotEvent>, ...events: object[]): ClassState => events.reduce(after, after(initialClassState(), snapshot(over)));
const answered = (id: number) => ({
  type: "my_doubt", t: 5_500 + id, id: `d${id}`, text: `Question ${id}?`, state: "answered", mine: true, answer: `Answer ${id}.`, by: "ai",
});
const inPrivate = (id: number, over: object = {}) => ({ type: "my_doubt", t: 5_500 + id, id: `d${id}`, text: "", state: "care", say: "Call 112.", ...over });
const quiz = {
  round_id: "q1", opens_at_ms: 6_000, closes_at_ms: 66_000, seconds: 60, kind: "open", purpose: "check", prompt: "Why?", options: [], graded: true,
  answered: 0, concept_id: "c", title: "Why", index: 1,
} as never;
const camera = { supported: true, on: false, failed: false, stream: null, turnOn: () => undefined, turnOff: () => undefined } as unknown as OwnCamera;
const Class: React.FC<{ controller: AiClassController }> = ({ controller }) => (
  <LiveClass controller={controller} camera={camera} hand={useInHand(controller)} onLeave={() => undefined} />
);

describe("the way from the line above the class to what it speaks of", () => {
  let box: HTMLDivElement;
  let root: Root;
  /** What was brought into view, by its first words. */
  let brought: string[];
  const calls = { readAnswer: vi.fn(), openPrivate: vi.fn(), keepPrivate: vi.fn(), tryAgain: vi.fn(), replyDoubt: vi.fn() };
  const show = (s: ClassState, over: object = {}) => {
    const { replyDoubt, ...own } = calls;
    const controller = {
      stage: "in", connection: "connected", heard: true, state: s, details: { teacherName: "Riya", title: "Speed" }, myName: "Priya", seen: false,
      signal: "good", face: { status: "none", mount: () => undefined }, speakerView: NO_SPEAKER_VIEW, ownTurn: NO_TURN,
      assist: { ...NO_ASSIST, replyDoubt }, serverNow: () => 6_000, react: () => undefined, unblockSound: async () => undefined, ...own, ...over,
    } as unknown as AiClassController;
    act(() => root.render(<Class controller={controller} />));
    act(() => void vi.advanceTimersByTime(1_300));
  };
  const page = () => document.body.textContent ?? "";
  /** The number on a phone's button for questions. */
  const badge = () => document.querySelector(`[aria-label="${en.doubts.title}. ${en.bar.ask}"]`)?.textContent?.replace(en.bar.ask, "");
  const sheet = () => document.querySelector('[role="dialog"]');
  const press = (label: string) => {
    const button = [...document.querySelectorAll("button")].find((b) => [b.textContent?.trim(), b.getAttribute("aria-label")].includes(label));
    if (!button) throw new Error(`no button "${label}"`);
    act(() => button.click());
    act(() => void vi.advanceTimersByTime(700));
  };
  const screenIs = (wide: boolean, low = false, strip = false, narrow = false) =>
    vi.stubGlobal("matchMedia", (media: string) => ({
      media, matches: media.includes("340") ? strip : media.includes("max-width") ? narrow : media.includes("height") ? low : wide, addEventListener: () => undefined, removeEventListener: () => undefined,
    }));

  beforeAll(async () => {
    await i18n.use(initReactI18next).init({ lng: "en", resources: { en: { aiClass: en } }, interpolation: { escapeValue: false } });
  });
  beforeEach(() => {
    vi.useFakeTimers();
    vi.clearAllMocks();
    brought = [];
    Element.prototype.scrollIntoView = function (this: Element) {
      brought.push(this.textContent ?? "");
    };
    // Nothing is in view by itself here: an answer stays unread until it is asked for.
    vi.stubGlobal("IntersectionObserver", class { observe() {} unobserve() {} disconnect() {} });
    vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
    box = document.body.appendChild(document.createElement("div"));
    root = createRoot(box);
  });
  afterEach(() => {
    act(() => root.unmount());
    box.remove();
    vi.useRealTimers();
    vi.unstubAllGlobals();
    delete (Element.prototype as Partial<Element>).scrollIntoView;
  });

  it("opens a phone's sheet at the answer, and at the top when it is opened by hand after that", () => {
    screenIs(false);
    show(state({ written: true }, ...[1, 2, 3, 4, 5].map(answered)));
    expect(page()).toContain("Riya answered your question.");
    expect(sheet()).toBeNull();
    press(en.notice.read);
    expect(sheet()?.textContent).toContain("Answer 5.");
    expect(brought).toHaveLength(1);
    expect(brought[0]).toContain("Question 5?");
    expect(document.activeElement?.textContent).toContain("Question 5?");
    press(en.bar.sheetClose);
    expect(sheet()).toBeNull();
    press(`${en.doubts.title}. ${en.bar.ask}`);
    expect(sheet()?.textContent).toContain("Answer 5.");
    expect(brought).toHaveLength(1);
  });

  it("puts a phone's sheet away for a question to the class", () => {
    screenIs(false);
    const s = state({ written: true }, answered(1));
    show(s);
    press(en.notice.read);
    expect(sheet()).not.toBeNull();
    show(after(s, { ...snapshot({ written: true, phase: "quiz", round: quiz }), seq: 11, t: 5_900 }));
    expect(sheet()).toBeNull();
    expect(page()).not.toContain(en.notice.read);
    // Opened by hand after the question, it begins at the box to write in; and so it does after a look at the scores.
    show(s);
    press(`${en.doubts.title}. ${en.bar.ask}`);
    expect(sheet()?.textContent).toContain("Answer 1.");
    for (const tab of [en.scores.title, en.doubts.title]) {
      act(() => [...document.querySelectorAll<HTMLElement>('[role="tab"]')].find((t) => t.textContent === tab)!.focus());
      act(() => void vi.advanceTimersByTime(700));
    }
    expect(sheet()?.textContent).toContain("Answer 1.");
    expect(brought).toHaveLength(1);
  });

  it("counts all that is private as one, and keeps what was begun there when a question puts the sheet away", () => {
    screenIs(false);
    const s = state({ written: true }, answered(1), inPrivate(2), inPrivate(3, { say: "They can read it." }));
    show(s);
    const ask = `${en.doubts.title}. ${en.bar.ask}`;
    expect(badge()).toBe("2");
    press(ask);
    const area = () => [...document.querySelectorAll("textarea")].at(-1)!;
    act(() => {
      Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, "value")!.set!.call(area(), "yes, he");
      area().dispatchEvent(new Event("input", { bubbles: true }));
    });
    show(after(s, { ...snapshot({ written: true, phase: "quiz", round: quiz }), seq: 11, t: 5_900 }));
    expect(sheet()).toBeNull();
    show(s);
    press(ask);
    expect(area().value).toBe("yes, he");
  });

  it("goes to the answer beside the class on a wide screen", () => {
    screenIs(true);
    show(state({ written: true }, answered(1)));
    press(en.notice.read);
    expect(sheet()).toBeNull();
    expect(brought).toHaveLength(1);
    expect(brought[0]).toContain("Answer 1.");
  });

  it("goes to the answer beside the class in a meeting too, also from the scores", () => {
    screenIs(true);
    const meeting = { meeting: { mic: false, sharing: false, visible: true, main: true, lent: false, closable: false, hand: null, backdrop: null } };
    const s = state({ written: true });
    const open = () => document.querySelector('[role="tab"][aria-selected="true"]')?.textContent;
    show(s, meeting);
    act(() => [...document.querySelectorAll<HTMLElement>('[role="tab"]')].find((one) => one.textContent?.includes(en.bar.scores))!.focus());
    expect(open()).toContain(en.bar.scores);
    show(after(s, answered(1)), meeting);
    press(en.notice.read);
    expect(open()).toContain(en.bar.ask);
    expect(sheet()).toBeNull();
    expect(brought[0]).toContain("Answer 1.");
  });

  /** What they wrote last, and it did not arrive. */
  const notArrived = (s: ClassState, about?: string) =>
    [
      { type: "doubt", text: "yes, he", ref: "k1", about, at: 6_000 } as const, { type: "doubt_left", ref: "k1", at: 6_100 } as const,
      { type: "tick", at: 14_000 } as const,
    ].reduce(classReducer, s);

  it("says on a phone that something they wrote did not arrive, and sends it again from there", () => {
    screenIs(false);
    const s = state({ written: true }, answered(1), inPrivate(2));
    show(s);
    expect(badge()).toBe("2");
    show(notArrived(s));
    expect([badge(), page().includes(en.notice.notSent)]).toEqual(["3", true]);
    press(en.retry);
    expect(calls.tryAgain).toHaveBeenCalledWith("k1");
    expect(sheet()).toBeNull(); // they stay with the class
    // One written under a private message belongs to that card.
    show(notArrived(s, "d2"));
    expect([badge(), page().includes(en.notice.notSent)]).toEqual(["2", true]);
    // Refused, it would be refused again: why is said where it was written.
    const sent = classReducer(s, { type: "doubt", text: "yes, he", ref: "k1", about: "d2", at: 6_000 });
    show(after(sent, { type: "doubt_refused", t: 6_000, reason: "full", ref: "k1" }));
    press(en.notice.read);
    expect(sheet()?.textContent).toContain(en.doubts.private.refused);
    expect(brought).toHaveLength(1);
    expect(document.activeElement?.getAttribute("aria-label")).toBe(en.doubts.private.title);
  });

  it("opens a private reply that has folded meanwhile with one tap, and nothing private for an ordinary answer", () => {
    screenIs(false);
    const reply = { answer: "I am here.", by: "staff", name: "Asha" };
    show(state({ written: true }, inPrivate(2, { ...reply, folded: true }), answered(3)));
    expect(page()).toContain(en.notice.answerPrivate);
    press(en.notice.read);
    expect(calls.openPrivate).toHaveBeenCalledTimes(1);
    // They have read it since. What is in the card stays as it is.
    const both = state({ written: true }, inPrivate(2, reply), answered(3));
    show(classReducer(both, { type: "answer_read", id: "d2", at: 6_100 }));
    expect(page()).toContain("Riya answered your question.");
    press(en.notice.read);
    expect(calls.openPrivate).toHaveBeenCalledTimes(1);
  });

  describe("in a meeting, which has the rest of the window", () => {
    const meeting = { mic: false, sharing: false, visible: true, main: true, lent: false, closable: false, hand: false, backdrop: null };
    const says = (text: string) => ({ type: "say", t: 5_100, seq: 11, id: "s1", text });
    const ranked = { written: true, leaderboard: [{ rank: 1, name: "Bela", points: 100, streak: 0 }] };
    const asked = state({ ...ranked, phase: "quiz", round: quiz }, says("Now you."));
    const reactions = () => document.querySelector(`[aria-label="${en.reactions.title}"]`);

    describe("for a learner, who sees it as with any teacher there", () => {
      const own = state(ranked, says("Force is a push."));
      const tabs = () => [...document.querySelectorAll<HTMLElement>("aside [role='tab']")];
      const chosen = () => tabs().find((tab) => tab.getAttribute("aria-selected") === "true")?.textContent;
      const choose = (label: string) => act(() => tabs().find((tab) => tab.textContent!.startsWith(label))!.focus());
      const face = () => document.querySelector("aside [role='group'][aria-label='Riya']");

      it("has her picture, the way to ask and the scores beside the whiteboard on a laptop", () => {
        screenIs(true);
        show(own, { meeting });
        for (const text of ["the sheet", "Force is a push."]) expect(page()).toContain(text);
        expect(face()).not.toBeNull();
        expect(reactions()).toBeNull();
        expect(chosen()).toBe(en.bar.ask);
        expect(document.querySelector("aside textarea")).not.toBeNull();
        choose(en.bar.scores);
        expect(document.querySelector("aside")!.textContent).toContain("Bela");
        // A question has her words in it. What they had open beside it stays.
        show(asked, { meeting });
        expect(page()).not.toContain("Now you.");
        expect(chosen()).toBe(en.bar.scores);
        expect(sheet()).toBeNull();
      });

      it("goes to the answer that it tells them of, from the scores too", () => {
        screenIs(true);
        show(state(ranked, answered(1)), { meeting });
        choose(en.bar.scores);
        expect(tabs()[0]!.textContent).toBe(`${en.bar.ask}1`);
        press(en.notice.read);
        expect(chosen()).toBe(en.bar.ask);
        expect(brought).toHaveLength(1);
        expect(brought[0]).toContain("Answer 1.");
        expect(sheet()).toBeNull();
      });

      it("has the same on a phone, however it is held, and opens it over the class", () => {
        // There are phones that are as wide as a small laptop when they are held sideways.
        for (const [wide, strip] of [[false, false], [false, true], [true, true]] as const) {
          screenIs(wide, true, strip);
          show(own, { meeting });
          for (const text of [strip ? "the sheet in a strip" : "the sheet", "Force is a push."]) expect(page()).toContain(text);
          expect(face()).not.toBeNull();
          expect(tabs()).toHaveLength(0);
          press(en.scores.title);
          expect(sheet()!.textContent).toContain("Bela");
          press(en.bar.sheetClose);
          show(state(ranked, answered(1)), { meeting });
          press(`${en.doubts.title} (1)`);
          expect(sheet()!.textContent).toContain("Answer 1.");
          show(asked, { meeting }); // a question does not wait behind it
          expect(sheet()).toBeNull();
          expect(page()).not.toContain("Now you.");
          show(state(ranked, answered(1)), { meeting });
          press(en.notice.read);
          expect(sheet()!.textContent).toContain("Answer 1.");
          press(en.bar.sheetClose);
        }
      });

      it("gives the sheet the room of her picture for what has to be in view as a whole", () => {
        const reveal = { type: "quiz_reveal", t: 6_000, seq: 12, round_id: "q1", kind: "open", answered: 1, people: 1, counts: [], correct_index: null, correct_text: "It pushes.", percent_correct: 100, fastest: null };
        const spoke = { ...says("Your turn, Priya."), seq: 13 };
        const [writing, turn, result, scores] = [
          own,
          state(ranked, spoke, { type: "floor_yours", t: 6_000, seconds: 30 }),
          state({ ...ranked, phase: "quiz", round: quiz }, reveal, spoke),
          state(ranked, spoke, { type: "leaderboard", t: 6_000, seq: 14, top: ranked.leaderboard, people: 2, show: true }),
        ];
        const size = () => face()!.className.split(" ").find((name) => name.startsWith("h-"));
        const column = () => document.querySelector("aside")!.className.split(" ").find((name) => name.startsWith("w-"));
        const herWords = "Your turn, Priya.";
        screenIs(false, true);
        for (const [s, height, heard] of [[writing, "h-screen-28", false], [asked, "h-14", false], [turn, "h-14", false], [result, "h-14", true], [scores, "h-14", true], [writing, "h-screen-28", false]] as const) {
          show(s, { meeting });
          expect(size()).toBe(height);
          expect(face()!.textContent).toContain(en.meet.ai); // however small her picture is, it says what she is
          expect(page().includes(herWords)).toBe(heard);
        }
        // Held sideways it is the column beside the sheet that is narrow then, as soon as her words are not in it.
        screenIs(false, true, true);
        for (const [s, width, heard] of [[writing, "w-60", false], [asked, "w-32", false], [turn, "w-32", false], [result, "w-60", true], [scores, "w-60", true]] as const) {
          show(s, { meeting });
          expect(column()).toBe(width);
          expect(face()!.textContent).toContain(en.meet.ai);
          expect(page().includes(herWords)).toBe(heard);
        }
        // With one of the meeting's own panels open beside it there is no room for her words at all.
        screenIs(false, true, true, true);
        for (const s of [writing, asked, result, scores]) {
          show(s, { meeting });
          expect(column()).toBe("w-32");
          expect(page()).not.toContain(herWords);
        }
      });

      it("leaves all of the card to the tab that is open", () => {
        screenIs(true);
        show(own, { meeting });
        for (const label of [en.bar.ask, en.bar.scores]) {
          choose(label);
          const closed = [...document.querySelectorAll("aside [role='tabpanel']")].filter((panel) => panel.hasAttribute("hidden"));
          expect(closed).toHaveLength(1);
          // Any display of its own would outdo `hidden`, and take half of the height.
          expect(closed[0]!.className.split(" ").filter((name) => ["flex", "grid", "block"].includes(name))).toEqual([]);
        }
      });

      it("has the class on our own screen as it always was", () => {
        for (const wide of [false, true]) {
          screenIs(wide, true, true);
          show(own, { meeting: null });
          expect(page()).toContain("the board");
          expect(page()).not.toContain("in a strip");
          expect(reactions()).not.toBeNull();
          expect(document.querySelector('[role="progressbar"]')).not.toBeNull();
          expect(document.querySelector("h1")!.className.split(" ")).not.toContain("sr-only");
        }
      });
    });

    describe("for whoever runs the class", () => {
      const runs = { staff: true, assistant: true, you: null };
      const staff = state({ ...ranked, ...runs }, says("Force is a push."));
      const panel = () => document.querySelector("aside")!;

      it("leaves the height to their panel", () => {
        const picture = () => panel().querySelector(".aspect-video");
        screenIs(true, true);
        show(staff, { meeting });
        expect(picture()).toBeNull();
        expect(reactions()).toBeNull();
        expect(panel().textContent).toContain("Riya");
        expect(page()).toContain("Force is a push.");
        expect(page()).not.toContain(en.header.assistant);
        // Her words are in the question.
        show(state({ ...ranked, ...runs, phase: "quiz", round: quiz }, says("Now you.")), { meeting });
        expect(page()).not.toContain("Now you.");
        screenIs(true);
        show(staff, { meeting });
        expect(picture()).not.toBeNull();
        expect(reactions()).not.toBeNull();
        show(staff, { meeting: null });
        expect(page()).toContain(en.header.assistant);
        // A narrow window has no height to spare either.
        screenIs(false, true);
        show(staff, { meeting });
        expect(reactions()).toBeNull();
      });

      it("gives the board all of the height on a phone held sideways, with everything else beside it", () => {
        for (const wide of [false, true]) {
          screenIs(wide, true, true);
          show(staff, { meeting });
          for (const text of ["the board in a strip", "Force is a push.", en.bar.run, en.bar.scores]) expect(page()).toContain(text);
          expect(document.querySelector('[role="progressbar"]')).toBeNull();
          expect(document.querySelector("h1")?.textContent).toBe("Speed");
          press(en.bar.run);
          expect(sheet()!.textContent).toContain(en.assist.title);
          press(en.bar.sheetClose);
        }
      });

      it("does not say the name of the class a second time", () => {
        screenIs(true);
        const title = () => document.querySelector("h1")!.className.split(" ");
        show(staff, { meeting });
        expect(title()).toContain("sr-only");
        show(staff, { meeting: null });
        expect(title()).not.toContain("sr-only");
        // Before it begins there is no topic: the name is all there is to say.
        show(state({ ...runs, phase: "lobby" }), { meeting });
        expect(title()).not.toContain("sr-only");
      });
    });
  });

  it("leaves the keyboard at the lines above the class when the one with the pressed button has gone", async () => {
    screenIs(true);
    const s = state({ written: true }, answered(1));
    show(s, { signal: "weak" });
    press(en.notice.notNow);
    await act(async () => undefined);
    expect(page()).not.toContain(en.notice.weak);
    const place = document.activeElement!;
    expect(place).not.toBe(document.body);
    expect(place.getAttribute("tabindex")).toBe("-1");
    expect(place.textContent).toBe(`Riya answered your question.${en.notice.read}`);
  });

  it("opens a learner's private message for whoever runs the class, and then says nothing more of it", () => {
    screenIs(false);
    const row = { id: "d9", text: "Somebody hits me", by: "Amit", votes: 0, state: "held", spoken: false, passed: false, to: 1, care: true };
    show(state({ staff: true, assistant: true }, { type: "desk", t: 5_600, doubts_open: 1, doubts: [row], hands: [], hands_up: 0, people: 12, staff: 1, questions_waiting: 0, step: { can_jump: true } }));
    // Not a word of it before it is opened: others may see this screen.
    expect(page()).toContain(en.notice.private);
    expect(page()).not.toContain("hits me");
    press(en.notice.read);
    expect(sheet()?.textContent).toContain("Somebody hits me");
    expect(page()).not.toContain(en.notice.private);
  });

  it("brings a reply that may not have been sent back to whoever runs the class, with their sheet closed", () => {
    screenIs(false);
    const row = { id: "d9", text: "Why does it fall?", by: "Amit", votes: 0, state: "shown", spoken: false, passed: false, to: 1 };
    const desk = { type: "desk", t: 5_600, doubts_open: 1, doubts: [row], hands: [], hands_up: 0, people: 12, staff: 1, questions_waiting: 0, step: { can_jump: true } };
    const s = state({ staff: true, assistant: true, written: true }, desk, { type: "answers", mode: "auto", able: true, n: 0, drafts: 0, unheard: false, items: [], chat: { n: 0, items: [] } });
    show(s);
    press(`${en.assist.title}. ${en.bar.run}`);
    press(en.assist.doubts.reply);
    const area = () => document.querySelector("textarea")!;
    act(() => {
      Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, "value")!.set!.call(area(), "It is pulled.");
      area().dispatchEvent(new Event("input", { bubbles: true }));
    });
    press("Send to 1 learner");
    expect(calls.replyDoubt).toHaveBeenCalledWith("d9", "It is pulled.", undefined);
    press(en.bar.sheetClose);
    expect(page()).not.toContain(en.notice.replyBack);
    act(() => void vi.advanceTimersByTime(8_000));
    act(() => void vi.advanceTimersByTime(1_300));
    expect(page()).toContain(en.notice.replyBack);
    press(en.notice.show);
    expect(sheet()?.textContent).toContain(en.assist.doubts.unsure);
    expect(area().value).toBe("It is pulled.");
    expect(brought.at(-1)).toContain("Why does it fall?");
  });
});

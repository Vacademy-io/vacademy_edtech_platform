import { describe, expect, it } from "vitest";

import { classReducer, doubtsLeft, initialClassState, type ClassAction, type ClassState, type OwnQuestion } from "./class-state";
import type { AnswersEvent, ClassEvent, MyDoubtEvent, MyQuestion, SnapshotEvent } from "./protocol";

const snapshot = (over: Partial<SnapshotEvent> = {}): SnapshotEvent => ({
  type: "snapshot", t: 5_000, server_ms: 5_000, seq: 10, phase: "teaching",
  progress: { topic_index: 0, topic_count: 1, topic_title: "Speed", done: 0, total: 2, percent: 0 },
  starts_at_ms: 1_000, class: { id: "c", title: "Speed", teacher_name: "Riya", language: "en" },
  board: { topic_id: "t1", ops: [] }, caption: null, round: null, reveal: null,
  you: { points: 0, streak: 0, rank: 1, of: 1, correct: 0, answered: 0 },
  leaderboard: [], doubts: [], my_doubts: [], my_questions: [], written: true, people: 1, hand: false, staff: false, paused: false,
  handover: false, ...over,
});
/** Device and server share a clock here. */
const inClass = (over: Partial<SnapshotEvent> = {}) =>
  classReducer(initialClassState(), { type: "event", event: snapshot(over), at: 5_000 });
const run = (state: ClassState, ...actions: ClassAction[]) => actions.reduce(classReducer, state);
const ev = (event: object, at = 6_000): ClassAction => ({ type: "event", event: { t: at, ...event } as ClassEvent, at });
const question = (over: Partial<MyQuestion> = {}): MyQuestion => ({
  id: "d1", text: "Why?", state: "reading", answer: null, by: null, name: null, part: null, corrected: false, mine: true, more: false, ...over,
});
const told = (over: Partial<MyDoubtEvent> = {}, at = 6_100): ClassAction => ev({ type: "my_doubt", ...question(), ...over }, at);
const ANSWER = { state: "answered", answer: "Because it falls.", by: "ai", part: "Gravity", more: true } as const;
const ask = (text: string, ref: string, at = 6_000): ClassAction => ({ type: "doubt", text, ref, at });
/** Written under their private message d1. */
const about = (ref: string, at = 6_000): ClassAction => ({ type: "doubt", text: "yes", ref, about: "d1", at });
const left = (ref: string, at = 6_050): ClassAction => ({ type: "doubt_left", ref, at });
const tick = (at: number, away = false): ClassAction => ({ type: "tick", at, away });
const own = (s: ClassState, id = "d1") => s.doubts.own.find((q) => q.id === id) as OwnQuestion;
const care = { text: "", state: "care", say: "Thank you for telling us." } as const;
const REPLY = { ...care, answer: "I am here.", by: "staff", name: "Asha Rao" } as const;

describe("a learner's own questions, where the teacher answers in writing", () => {
  it("follows one from the box to its answer, and knows whether it was read", () => {
    const sent = run(inClass(), ask("Why?", "k1"));
    expect(sent.doubts.outgoing).toMatchObject({ status: "sending", ref: "k1" });
    const reading = run(sent, told({ ref: "k1" }));
    // From here it is one of theirs, and nothing is said of it under the box any more.
    expect(reading.doubts).toMatchObject({ outgoing: null, mine: ["d1"], own: [{ id: "d1", state: "reading", unread: false }] });
    expect(run(reading, { type: "tick", at: 14_000 }).doubts.outgoing).toBeNull();
    const answered = run(reading, told(ANSWER, 8_000));
    expect(own(answered)).toMatchObject({ ...ANSWER, unread: true, at: 8_000 });
    const read = run(answered, { type: "answer_read", id: "d1", at: 9_000 });
    expect(own(read).unread).toBe(false);
    expect(run(read, { type: "answer_read", id: "d1", at: 9_000 })).toBe(read);
    // The same answer said again (a snapshot, a teacher put right who asked) is no news; another one is.
    expect(own(run(read, told(ANSWER, 9_500))).unread).toBe(false);
    expect(own(run(read, told({ ...ANSWER, answer: "It is pulled down.", by: "staff", name: "Asha Rao", corrected: true }, 9_500))).unread).toBe(true);
  });

  it("takes the newest word about a question, whichever way it came", () => {
    const answered = run(inClass(), told(ANSWER, 8_000));
    // Said before the answer and arriving after it: as a message, and in a snapshot that took the slower way.
    expect(run(answered, told({}, 7_000))).toMatchObject({ doubts: answered.doubts });
    const late = run(answered, ev(snapshot({ t: 7_500, seq: 11, my_questions: [question()] }), 8_100));
    expect(own(late)).toMatchObject({ state: "answered", unread: true });
    const newer = run(answered, ev(snapshot({ t: 9_000, seq: 11, my_questions: [question({ ...ANSWER, more: false })] }), 9_100));
    expect(own(newer)).toMatchObject({ state: "answered", more: false, unread: true });
  });

  it("is told why a question was not taken, and that nothing was heard of one", () => {
    const sent = run(inClass(), ask("?", "k1"));
    expect(run(sent, ev({ type: "doubt_refused", reason: "short", ref: "k1" })).doubts.outgoing).toMatchObject({ status: "refused", why: "short" });
    expect(run(sent, ev({ type: "doubt_refused", reason: "short", ref: "k0" })).doubts.outgoing?.status).toBe("sending");
    expect(run(sent, ev({ type: "doubt_refused", reason: "full" })).doubts.outgoing?.status).toBe("sending");
    // Six seconds from when it left this device; not while the line is down, or while the class changes server.
    expect(run(sent, tick(60_000)).doubts.outgoing?.status).toBe("sending");
    const gone = run(sent, left("k1"), left("k1", 12_000));
    expect(run(gone, tick(12_050)).doubts.outgoing?.status).toBe("sending");
    expect(run(gone, tick(12_051)).doubts.outgoing?.status).toBe("not_taken");
    expect(run(gone, tick(60_000, true)).doubts.outgoing?.status).toBe("sending");
    expect(run(gone, { type: "teacher_left", at: 7_000 }, tick(60_000)).doubts.outgoing?.status).toBe("sending");
  });

  it("has what was not confirmed go once more, under its name, to whoever hears this device next", () => {
    const gone = run(inClass(), ask("Why?", "k1"), left("k1"));
    const late = run(gone, tick(13_000), { type: "answer_read", id: "k1", at: 13_100 });
    expect(late.doubts.outgoing).toMatchObject({ status: "not_taken", seen: true });
    const anew = { text: "Why?", ref: "k1", status: "sending", leftAt: null };
    for (const before of [gone, late]) {
      const back = run(before, { type: "connected", at: 14_000 });
      expect(back.doubts.outgoing).toMatchObject(anew);
      expect(back.doubts.outgoing?.seen).not.toBe(true); // should it fail again, they are told again
      // ... also when she comes in after this device, which already waits to hear how things stand.
      expect(run(back, left("k1", 14_100), { type: "teacher_joined", at: 14_200 }).doubts.outgoing).toMatchObject(anew);
      const moving = run(before, ev({ type: "control", seq: 11, paused: false, ending: false, handover: true }, 14_000));
      expect(moving.doubts.outgoing).toBe(before.doubts.outgoing);
      expect(run(moving, ev(snapshot({ t: 15_000, seq: 12, got: [] }), 15_000)).doubts.outgoing).toMatchObject(anew);
    }
    expect(run(late, { type: "doubt_retry", ref: "k1", at: 14_000 }).doubts.outgoing).toMatchObject(anew);
    expect(run(late, { type: "doubt_retry", ref: "k0", at: 14_000 })).toBe(late);
    // One that was refused is not asked again and again.
    const refused = run(gone, ev({ type: "doubt_refused", reason: "short", ref: "k1" }), { type: "connected", at: 14_000 });
    expect(refused.doubts.outgoing).toMatchObject({ status: "refused" });
    expect(run(refused, { type: "doubt_retry", ref: "k1", at: 14_000 })).toBe(refused);
    // Not sent before the class was over: it will not arrive.
    const over = (s: ClassState) => run(s, ev({ type: "ended", seq: 11, reason: "completed", podium: [] }, 7_000)).doubts.outgoing?.status;
    expect([over(run(inClass(), ask("Why?", "k1"))), over(gone)]).toEqual(["not_taken", "sending"]);
  });

  it("says it is still not clear once, and keeps the answer from before in sight", () => {
    const answered = run(inClass(), told(ANSWER, 8_000), { type: "answer_read", id: "d1", at: 8_100 });
    const again = run(answered, { type: "doubt_again", id: "d1", at: 9_000 });
    expect(own(again).more).toBe(false);
    const explaining = run(again, told({ state: "reading", answer: ANSWER.answer, by: null }, 9_100));
    expect(own(explaining)).toMatchObject({ state: "reading", answer: ANSWER.answer, unread: false });
    expect(own(run(explaining, told({ ...ANSWER, answer: "Think of a stone." }, 12_000)))).toMatchObject({ unread: true });
  });

  it("follows a question onto the one that stood on the class's list already", () => {
    const item = { id: "d1", text: "Why?", by: "Amit", votes: 1, spoken: false, answered: false };
    const mine = run(inClass({ doubts: [item] }), told({ id: "d5" }), told({ id: "d1", state: "shown", was: "d5" }, 7_000));
    expect(mine.doubts).toMatchObject({ own: [{ id: "d1" }], mine: [], voted: ["d1"] });
    // One they only voted for: its answer reaches them too, and it does not become theirs.
    const voted = run(inClass({ doubts: [item] }), { type: "upvote", doubtId: "d1", at: 6_000 }, told({ ...ANSWER, by: "staff", mine: false }, 8_000));
    expect(voted.doubts).toMatchObject({ mine: [], voted: ["d1"], own: [{ mine: false, unread: true }] });
  });

  it("shows what a private message is told until it is closed, and again only for something new", () => {
    const s = run(inClass(), ask("...", "k1"), told({ ref: "k1" }), told(care, 7_000));
    expect(s.doubts.outgoing).toBeNull();
    expect(own(s)).toMatchObject({ text: "", say: care.say, unread: true });
    const closed = run(s, { type: "answer_closed", id: "d1", at: 8_000 });
    expect(own(closed)).toMatchObject({ closed: true, unread: false });
    expect(own(run(closed, ev(snapshot({ t: 9_000, seq: 11, my_questions: [question(care)] }), 9_000))).closed).toBe(true);
    expect(own(run(closed, told(REPLY, 10_000)))).toMatchObject({ closed: false, unread: true, answer: "I am here." });
    // One a snapshot does not have was put away on another screen of theirs. (Unless it is newer, or there were too many.)
    const without = (over: Partial<SnapshotEvent>) => run(s, ev(snapshot({ seq: 11, ...over }), 9_000)).doubts;
    expect(without({ t: 9_000 })).toMatchObject({ own: [], outgoing: null });
    expect(without({ t: 6_900 }).own).toHaveLength(1);
    const ten = Array.from({ length: 10 }, (_, i) => question({ ...care, id: `d${i + 5}` }));
    expect(without({ t: 9_000, my_questions: ten }).own).toHaveLength(11);
    expect(without({ t: 9_000, my_questions: ten.slice(1) }).own).toHaveLength(9);
  });

  it("keeps what was told in private a while ago folded, until it is asked for or a person writes", () => {
    const s = inClass({ my_questions: [question({ ...care, folded: true }), question({ ...care, id: "d2", folded: true, answer: "I am here.", by: "staff", name: "Asha" })] });
    // Somebody else may be looking by now. Of all that, only what a person wrote back is news.
    expect(s.doubts.own.map((q) => [q.id, q.folded, q.unread])).toEqual([["d1", true, false], ["d2", true, true]]);
    const opened = run(s, { type: "private_opened", at: 6_000 });
    expect(opened.doubts.own.map((q) => q.folded)).toEqual([false, false]);
    expect(run(opened, { type: "private_opened", at: 6_100 })).toBe(opened);
    // The teacher cannot know that it was opened here, or when it was last read: her next word on how things stand leaves it open.
    const later = { my_questions: [question({ ...care, folded: true }), question({ ...care, id: "d2", folded: true, answer: "I am here.", by: "staff", name: "Asha" })] };
    expect(run(opened, ev(snapshot({ t: 9_000, seq: 11, ...later }), 9_000)).doubts.own.map((q) => q.folded)).toEqual([false, false]);
    // What is written while they are here is said openly, and is news.
    expect(own(run(s, told({ ...care, answer: "Call me.", by: "staff", name: "Asha" }, 9_000)))).toMatchObject({ folded: false, unread: true });
    const fresh = run(inClass(), told(care, 6_100), ev(snapshot({ t: 9_000, seq: 11, my_questions: [question({ ...care, folded: true })] }), 9_000));
    expect(own(fresh)).toMatchObject({ folded: false, unread: true });
  });

  it("folds what is private by itself, a while after they last had to do with it", () => {
    const shut = (s: ClassState, at: number) => own(run(s, tick(at))).folded;
    const unread = run(inClass(), told(care, 6_100));
    expect(shut(unread, 900_000)).toBe(false); // not seen yet
    const read = run(unread, { type: "answer_read", id: "d1", at: 10_000 });
    expect([shut(read, 70_000), shut(read, 70_001)]).toEqual([false, true]);
    // Opened again it folds again, and never while they are writing under it.
    const again = run(read, tick(70_001), { type: "private_opened", at: 80_000 });
    expect([shut(again, 140_000), shut(again, 140_001)]).toEqual([false, true]);
    const writing = run(again, { type: "private_kept", empty: false, at: 120_000 });
    expect([shut(writing, 720_000), shut(writing, 720_001)]).toEqual([false, true]);
    expect(run(writing, { type: "private_kept", empty: false, at: 123_000 })).toBe(writing);
    expect(shut(run(writing, { type: "private_kept", empty: false, at: 126_000 }), 720_001)).toBe(false);
    // All of it gone again there is nothing to lose: it is open for as long as when they only read it.
    const emptied = run(writing, { type: "private_kept", empty: true, at: 121_000 });
    expect([shut(emptied, 181_000), shut(emptied, 181_001)]).toEqual([false, true]);
    expect(shut(run(emptied, { type: "private_kept", empty: false, at: 121_500 }), 181_001)).toBe(false);
    // The class says anew how things stand, and they are still writing.
    const anew = run(writing, ev(snapshot({ t: 130_000, seq: 11, my_questions: [question({ ...care, folded: true })] }), 130_000));
    expect([shut(anew, 720_000), shut(anew, 720_001)]).toEqual([false, true]);
    // Nor is there anything to lose where they cannot write any more: an older server has the class, or it is over.
    const old: Partial<SnapshotEvent> = snapshot({ t: 130_000, seq: 11 });
    delete old.my_questions;
    const elsewhere = run(writing, ev(old, 130_000));
    expect([shut(elsewhere, 140_000), shut(elsewhere, 140_001)]).toEqual([false, true]);
    const over = run(writing, ev({ type: "ended", seq: 11, reason: "completed", podium: [] }, 130_000));
    expect(own(over).folded).toBe(true);
    const looked = run(over, { type: "private_opened", at: 131_000 });
    expect([shut(looked, 191_000), shut(looked, 191_001)]).toEqual([false, true]);
    // Put away, nothing of it is under their hands: what they are told next folds as ever.
    const next = run(writing, { type: "answer_closed", id: "d1", at: 130_000 }, told({ ...care, id: "d2" }, 131_000), { type: "answer_read", id: "d2", at: 132_000 });
    expect(own(run(next, tick(192_001)), "d2").folded).toBe(true);
    const sent = run(writing, about("k2", 300_000)); // from here as before
    expect([shut(sent, 360_000), shut(sent, 360_001)]).toEqual([false, true]);
    // What a person wrote back is there for longer. Their ordinary questions stay as they are.
    const reply = run(read, told(REPLY, 20_000), { type: "answer_read", id: "d1", at: 21_000 });
    expect([shut(reply, 621_000), shut(reply, 621_001)]).toEqual([false, true]);
    expect(shut(run(read, told(REPLY, 20_000)), 900_000)).toBe(false); // read was what they were told before, not this
    expect(shut(run(inClass(), told(ANSWER), { type: "answer_read", id: "d1", at: 7_000 }), 900_000)).toBe(false);
  });

  it("knows a private message has arrived by its name, for a snapshot does not repeat its words", () => {
    const sent = run(inClass(), ask("My father hits me", "k1"), left("k1"));
    const back = (got?: string[]) => run(sent, ev(snapshot({ t: 9_000, seq: 11, got, my_questions: [question(care)] }), 9_000), tick(14_000)).doubts.outgoing;
    expect([back(["k0", "k1"]), back(["k1", "k2"])]).toEqual([null, null]);
    for (const got of [["k0"], [], undefined]) expect(back(got)).toMatchObject({ status: "not_taken" });
    // The same words in another question of theirs do not say that this one arrived, where she says what did.
    const twice = run(inClass(), ask("Why?", "k1"), ev(snapshot({ t: 9_000, seq: 11, got: [], my_questions: [question()] }), 9_000));
    expect(twice.doubts.outgoing).toMatchObject({ status: "sending" });
  });

  it("keeps what was written under a private message apart from their questions, and knows it by its name alone", () => {
    const s = run(inClass(), told(care), told({ id: "d0", text: "yes" }), ask("What is g?", "k1"), about("k2"));
    expect(s.doubts).toMatchObject({ outgoing: { text: "What is g?", status: "sending" }, aside: { about: "d1", status: "sending" } });
    // The same word stands in an ordinary question of theirs: that does not say that this one arrived.
    const same = { t: 9_000, seq: 11, my_questions: [question(care), question({ id: "d0", text: "yes" })] };
    expect(run(s, ev(snapshot({ ...same, got: ["k1"] }), 9_000)).doubts).toMatchObject({ outgoing: null, aside: { status: "sending" } });
    for (const arrived of [run(s, ev(snapshot({ ...same, got: ["k2"] }), 9_000)), run(s, told({ ...care, id: "d2", ref: "k2" }, 7_000))]) {
      expect(arrived.doubts).toMatchObject({ outgoing: { status: "sending" }, aside: { status: "sent", text: "" } }); // its words are kept no longer than needed
      expect(run(arrived, tick(14_000), { type: "connected", at: 14_500 }).doubts.aside?.status).toBe("sent");
      expect(run(arrived, about("k3", 15_000)).doubts.aside).toMatchObject({ status: "sending", ref: "k3" });
    }
    expect(run(s, ev({ type: "doubt_refused", reason: "full", ref: "k2" })).doubts).toMatchObject({ outgoing: { status: "sending" }, aside: { status: "refused" } });
    // Put away: one that failed goes too, one on its way still goes.
    const failed = run(s, left("k1"), left("k2"), tick(14_000));
    expect(failed.doubts).toMatchObject({ outgoing: { status: "not_taken" }, aside: { status: "not_taken" } });
    expect(run(failed, { type: "answer_closed", id: "d1", at: 15_000 }).doubts).toMatchObject({ outgoing: { status: "not_taken" }, aside: null });
    const closed = run(s, { type: "answer_closed", id: "d1", at: 6_500 });
    expect(closed.doubts.aside).toMatchObject({ status: "sending", closed: true });
    expect(run(closed, { type: "answer_closed", id: "d1", at: 6_600 }).doubts.aside).toMatchObject({ status: "sending", closed: true });
    const lost = run(closed, left("k2"), tick(14_000));
    expect(lost.doubts.aside).toMatchObject({ status: "not_taken", closed: true });
    // That brings the card back, and it can be put away once more.
    for (const back of [lost, run(closed, ev({ type: "doubt_refused", reason: "full", ref: "k2" }))]) {
      expect(run(back, { type: "answer_closed", id: "d1", at: 15_000 }).doubts.aside).toBeNull();
    }
  });

  it("takes the word that what they wrote in private has arrived for no more than that", () => {
    const s = run(inClass(), told(care), { type: "answer_read", id: "d1", at: 6_200 }, about("k2", 7_000));
    const close: ClassAction = { type: "answer_closed", id: "d1", at: 7_500 };
    const receipt = { ...care, say: "Sent.", id: "d2" };
    const listed = { t: 8_000, seq: 11, got: ["k2"], my_questions: [question(care), question(receipt)] };
    for (const word of [told({ ...receipt, ref: "k2" }, 8_000), ev(snapshot(listed), 8_000)]) {
      expect(own(run(s, word), "d2")).toMatchObject({ unread: false, closed: false, seenAt: 8_000 });
      expect(own(run(s, word, tick(68_001)), "d2").folded).toBe(true);
      // They had put the card away: it does not come back for this, and does for what a person writes.
      expect(run(s, close, word).doubts.own.map((q) => q.closed)).toEqual([true, true]);
      expect(own(run(s, close, word, told({ ...REPLY, id: "d2" }, 9_000)), "d2")).toMatchObject({ unread: true, closed: false });
    }
    // Somebody had written back before this device heard that it arrived.
    expect(own(run(s, close, told({ ...REPLY, id: "d2", ref: "k2" }, 8_000)), "d2")).toMatchObject({ unread: true, closed: false });
    // Another private message that a snapshot brings is no receipt.
    expect(own(run(s, ev(snapshot({ ...listed, got: ["k0"] }), 8_000)), "d2")).toMatchObject({ unread: true });
  });

  it("sends nothing private to a server that would put it on the class's list", () => {
    const s = run(inClass(), told(care), about("k2"), left("k2"));
    expect(s.doubts.privately).toBe(true);
    const old: Partial<SnapshotEvent> = snapshot({ t: 9_000, seq: 11 });
    delete old.my_questions;
    const back = run(s, ev(old, 9_000));
    expect(back.doubts).toMatchObject({ privately: false, aside: { status: "not_taken" } });
    expect(run(back, { type: "connected", at: 10_000 }).doubts.aside?.status).toBe("not_taken");
    const on = run(back, { type: "teacher_left", at: 10_000 }, ev(snapshot({ t: 11_000, seq: 12, got: [], my_questions: [question(care)] }), 11_000));
    expect(on.doubts).toMatchObject({ privately: true, aside: { text: "yes", status: "sending", leftAt: null } });
  });

  it("still takes what a learner in trouble is told when the class is over", () => {
    const s = run(inClass(), ask("My father hits me", "k1"), told({ ref: "k1" }), ev({ type: "ended", seq: 11, reason: "completed", podium: [] }, 7_000));
    expect(s.ended).not.toBeNull();
    // The last page may be looked at together: there it takes a tap to read it.
    expect(own(run(s, told({ text: "", state: "care", say: "Call 112." }, 7_500)))).toMatchObject({ state: "care", say: "Call 112.", unread: true, folded: true });
  });

  it("folds what is private when the class is over, however that is said", () => {
    const s = run(inClass(), told(care), told({ ...REPLY, id: "d2" }), { type: "private_opened", at: 7_000 });
    const list = { my_questions: [question(care), question({ ...REPLY, id: "d2" })] };
    const phase = ev({ type: "phase", seq: 11, phase: "ended", progress: snapshot().progress, topic_id: null }, 8_000);
    const ended = (seq: number) => ev({ type: "ended", seq, reason: "completed", podium: [] }, 8_000);
    const over: ClassAction = { type: "over", reason: null, at: 8_000 };
    const report = { type: "report", report: { state: "ended", podium: [] }, at: 9_500 } as unknown as ClassAction;
    const ends: ClassAction[][] = [
      [phase, ended(12)], [ended(11)], [over], [ev(snapshot({ t: 8_000, seq: 11, phase: "ended", ...list }), 8_000)], [report],
    ];
    for (const end of ends) {
      const last = run(s, ...end);
      expect(last.phase).toBe("ended");
      expect(last.doubts.own.map((q) => q.folded)).toEqual([true, true]);
      // What they open on the last page stays open, whatever else says that the class is over.
      const opened = run(last, { type: "private_opened", at: 9_000 }, ended(13), report, over, { type: "tick", at: 9_600 });
      expect(opened.doubts.own.map((q) => q.folded)).toEqual([false, false]);
    }
  });

  it("tells whoever wrote a reply which one was refused, and how many have asked it by now", () => {
    const staff = inClass({ staff: true, assistant: true });
    const refused = run(staff, ev({ type: "control_refused", action: "reply_doubt", reason: "more", doubt_id: "d7", to: 3 }));
    expect(refused.controlNote).toMatchObject({ action: "reply_doubt", reason: "more", doubtId: "d7", to: 3 });
  });

  it("learns its questions again after a reload: at most the newest answer is news", () => {
    const theirs = [question({ ...ANSWER, id: "d2" }), question({ id: "d9", text: "How?" }), question({ ...ANSWER, id: "d10", text: "When?" })];
    const s = inClass({ my_questions: theirs });
    expect(s.doubts.own.map((q) => [q.id, q.unread])).toEqual([["d2", false], ["d9", false], ["d10", true]]);
    expect(s.doubts).toMatchObject({ mine: ["d2", "d9", "d10"], outgoing: null });
  });

  it("asks again by itself what a server lost, and lets go of what only changed its number", () => {
    const s = run(inClass(), told({ id: "d1" }), told({ id: "d2", text: "How?" }, 6_200));
    const lost = run(s, ev(snapshot({ t: 9_000, seq: 11, my_questions: [question()] }), 9_000));
    expect(lost.doubts.own.map((q) => q.id)).toEqual(["d1"]);
    expect(lost.doubts.outgoing).toMatchObject({ text: "How?", status: "sending", leftAt: null, ref: "again-d2" });
    const named = run(inClass(), ask("How?", "k1"), told({ id: "d2", text: "How?", ref: "k1" }), told({ id: "d2", text: "How?", state: "shown" }, 7_000));
    const lists = (got: string[]) => run(named, ev(snapshot({ t: 9_000, seq: 11, got, my_questions: [] }), 9_000)).doubts.outgoing;
    expect(lists([])).toMatchObject({ text: "How?", status: "sending", ref: "k1" });
    expect(lists(["k1"])).toBeNull(); // she had it, and is done with it
    // Not one they only voted for, nor one that was dealt with.
    const done = run(inClass(), told({ id: "d1", mine: false, state: "shown" }), told({ ...ANSWER, id: "d2" }), told({ id: "d3", state: "chat" }), told({ ...care, id: "d4" }));
    expect(run(done, ev(snapshot({ t: 9_000, seq: 11, got: [], my_questions: [] }), 9_000)).doubts).toMatchObject({ own: [], outgoing: null });
    const renumbered = run(s, ev(snapshot({ t: 9_000, seq: 11, my_questions: [question(), question({ id: "d0", text: "how? ", state: "shown" })] }), 9_000));
    expect(renumbered.doubts).toMatchObject({ outgoing: null, own: [{ id: "d0" }, { id: "d1" }] });
    // The one just sent is found under its words, when the teacher's own word about it was lost. (She tidies them.)
    const found = run(inClass(), ask("How \u200b come?", "k1"), ev(snapshot({ t: 9_000, seq: 11, my_questions: [question({ id: "d2", text: "How come?" })] }), 9_000));
    expect(found.doubts).toMatchObject({ outgoing: null, own: [{ id: "d2" }] });
    // ... and one an older server had taken is, from here on, the question itself.
    const older = run(inClass(), ask("How?", "k1"), ev({ type: "doubt_ack", id: "d2", state: "waiting" }), ev(snapshot({ t: 9_000, seq: 11, got: [], my_questions: [question({ id: "d2", text: "How?", state: "waiting" })] }), 9_000));
    expect(older.doubts).toMatchObject({ outgoing: null, own: [{ id: "d2" }] });
    // Twenty are all a snapshot holds: older ones are not lost.
    const many = Array.from({ length: 20 }, (_, i) => question({ id: `d${i + 5}`, text: `q${i}` }));
    expect(run(s, ev(snapshot({ t: 9_000, seq: 11, my_questions: many }), 9_000)).doubts).toMatchObject({ outgoing: null, own: { length: 22 } });
    // Private messages come beside the twenty: one of them is none of the twenty.
    const few = [...many.slice(1), question({ id: "d40", text: "", state: "care", say: "Call 112." })];
    expect(run(s, ev(snapshot({ t: 9_000, seq: 11, my_questions: few }), 9_000)).doubts.outgoing).toMatchObject({ text: "How?", status: "sending" });
  });

  it("asks once how a question stands when nothing is heard of it for long", () => {
    const s = run(inClass(), told());
    expect(run(s, { type: "tick", at: 20_000 }).snapshotNeeded).toBe(false);
    const chased = run(s, { type: "tick", at: 27_000 });
    expect(chased.snapshotNeeded).toBe(true);
    const still = run(chased, ev(snapshot({ t: 28_000, seq: 11, my_questions: [question()] }), 28_000), { type: "tick", at: 60_000 });
    expect(still).toMatchObject({ snapshotNeeded: false, doubts: { own: [{ state: "reading" }] } });
    expect(run(inClass(), told(ANSWER), { type: "tick", at: 90_000 }).snapshotNeeded).toBe(false);
  });

  it("may ask on where she answers in writing, and three at a time elsewhere", () => {
    const three = [told({ id: "d1", state: "shown" }), told({ id: "d2", state: "waiting" }), told({ id: "d3", state: "shown" })];
    expect(doubtsLeft(run(inClass(), ...three))).toBe(3);
    const list = run(inClass({ written: false }), ...three);
    expect(doubtsLeft(list)).toBe(0);
    // Answered, or kept for a person: no longer one of the three.
    expect(doubtsLeft(run(list, told(ANSWER, 7_000), told({ id: "d3", state: "held" }, 7_000)))).toBe(2);
    expect(run(list, ev({ type: "control", seq: 11, paused: false, ending: false, written: true })).written).toBe(true);
    expect(run(inClass(), ev({ type: "control", seq: 11, paused: false, ending: false })).written).toBe(false);
  });

  it("keeps the list of written answers for whoever runs the class, and for nobody else", () => {
    const answers = { type: "answers", t: 1, mode: "auto", able: true, n: 0, drafts: 0, unheard: false, items: [], chat: { n: 0, items: [] } } satisfies AnswersEvent;
    expect(run(inClass(), ev(answers)).answers).toBeNull();
    expect(run(inClass({ staff: true, assistant: true }), ev(answers)).answers).toMatchObject({ mode: "auto" });
  });
});

import { describe, expect, it } from "vitest";

import recording from "./__fixtures__/class-events.json";
import {
  canAnswer, classReducer, doubtsLeft, initialClassState, msUntil, questionMsLeft, serverNow, whiteboardProps, WRITE_EVERY_MS,
  type ClassAction, type ClassState,
} from "./class-state";
import type { ClassEvent, MyClassReport, QuizOpenEvent, SnapshotEvent } from "./protocol";

type Seat = keyof typeof recording.seats;
/** A device clock far off the server's, so a mix-up of the two shows. */
const DEVICE_ZERO = 1_000_000_000_000;
const at = (seconds: number) => DEVICE_ZERO + Math.round(seconds * 1000);

/** Play one learner's recording up to (and including) a second, as the device would live it. */
function replay(seat: Seat, untilSeconds = Infinity, local: [number, (s: ClassState) => ClassAction | null][] = []): ClassState {
  let state = initialClassState();
  const mine = [...local];
  for (const [seconds, event] of recording.seats[seat].events as unknown as [number, ClassEvent][]) {
    while (mine.length && mine[0]![0] <= Math.min(seconds, untilSeconds)) {
      const [when, make] = mine.shift()!;
      const action = make(state);
      if (action) state = classReducer(state, { ...action, at: at(when) });
    }
    if (seconds > untilSeconds) break;
    state = classReducer(state, { type: "tick", at: at(seconds) });
    state = classReducer(state, { type: "event", event, at: at(seconds) });
  }
  return state;
}

const run = (state: ClassState, ...actions: ClassAction[]) => actions.reduce(classReducer, state);
const ev = (event: unknown, when = 0): ClassAction => ({ type: "event", event: event as ClassEvent, at: at(when) });

const snapshot = (over: Partial<SnapshotEvent> = {}): SnapshotEvent => ({
  type: "snapshot", t: 5_000, server_ms: 5_000, seq: 10, phase: "teaching",
  progress: { topic_index: 0, topic_count: 1, topic_title: "Speed", done: 0, total: 2, percent: 0 },
  starts_at_ms: 1_000, class: { id: "c", title: "Speed", teacher_name: "Riya", language: "en" },
  board: { topic_id: "t1", ops: [] }, caption: null, round: null, reveal: null,
  you: { points: 0, streak: 0, rank: 1, of: 1, correct: 0, answered: 0 },
  leaderboard: [], doubts: [], my_doubts: [], people: 1, hand: false, staff: false, paused: false, handover: false, ...over,
});
const question = (over: Partial<QuizOpenEvent> = {}): QuizOpenEvent => ({
  type: "quiz_open", t: 5_000, seq: 11, round_id: "q1", kind: "mcq", prompt: "2 + 2?", options: ["4", "5"], number: 1,
  opens_at_ms: 5_000, closes_at_ms: 15_000, seconds: 10, remaining_ms: 10_000, ...over,
});
/** A device whose clock is the server's, in the class, with the last seq at 10. */
const inClass = (over: Partial<SnapshotEvent> = {}) =>
  classReducer(initialClassState(), { type: "event", event: snapshot(over), at: 5_000 });

describe("the recorded class, as each learner lived it", () => {
  it.each([
    ["amit", { points: 3715, rank: 1, correct: 4, answered: 4, best_streak: 4, weak: 0 }],
    ["bela", { points: 100, rank: 3, correct: 0, answered: 4, best_streak: 0, weak: 4 }],
    ["chetan", { points: 2209, rank: 2, correct: 3, answered: 3, best_streak: 2, weak: 1 }],
  ] as const)("%s ends with the right result", (seat, want) => {
    const s = replay(seat);
    expect(s.phase).toBe("ended");
    expect(s.lastSeq).toBe(100_116);
    expect(s.snapshotSeen).toBe(true);
    expect(s.snapshotNeeded).toBe(false);
    expect(s.ended).toEqual({
      podium: [
        { rank: 1, name: "Amit", points: 3715 }, { rank: 2, name: "Chetan", points: 2209 }, { rank: 3, name: "Bela", points: 100 },
      ],
      // the recording was made before the teacher said whether a class was given: its screens go by the reason
      people: 3, questions: 4, reason: "completed", given: null,
    });
    expect(s.report).toMatchObject({
      points: want.points, rank: want.rank, of: 3, correct: want.correct, answered: want.answered, questions: 4,
      best_streak: want.best_streak,
    });
    expect(s.report?.weak).toHaveLength(want.weak);
    expect(s.report).not.toHaveProperty("type");
    // the standing kept along the way agrees with the report: nothing was counted twice
    expect(s.you).toMatchObject({ points: want.points, rank: want.rank, of: 3, correct: want.correct, answered: want.answered });
    expect(s.progress?.percent).toBe(100);
    expect(s.question).toBeNull();
    expect([s.paused, s.oneMoment, s.ending, s.leaderboard.onShow]).toEqual([false, false, false, false]);
    expect(s.leaderboard.top.map((r) => r.name)).toEqual(["Amit", "Chetan", "Bela"]);
    expect(s.doubts.answered.map((d) => [d.by, d.question])).toEqual([
      ["Chetan", "Can speed ever be negative?"], ["Bela", "What is the difference between speed and velocity?"],
    ]);
    expect(s.caption?.text).toContain("That is the end of today's class.");
  });

  it("waits in the lobby with the bell time and the people", () => {
    const s = replay("bela", 20);
    expect(s.phase).toBe("lobby");
    expect(s.people).toBe(3);
    expect(s.info).toMatchObject({ title: "Speed, distance and time", teacher_name: "Riya" });
    // the bell rang at 35.5 s of the recording (its face takes a moment)
    expect(msUntil(s, s.startsAtMs!, at(20)) / 1000).toBeGreaterThan(14);
    expect(msUntil(s, s.startsAtMs!, at(20)) / 1000).toBeLessThan(16.5);
  });

  it("shows an open question with the time left on the server clock", () => {
    const opened = recording.seats.bela.events.find(([, e]) => (e as { round_id?: string; type: string }).type === "quiz_open"
      && (e as { round_id?: string }).round_id === "q1-concept-1-1")!;
    const seconds = opened[0] as number;
    const s = replay("bela", seconds + 0.5);
    expect(s.phase).toBe("quiz");
    expect(s.question).toMatchObject({ closed: false, answer: { status: "none" } });
    expect(s.question?.round.options).toHaveLength(3);
    expect(questionMsLeft(s, at(seconds))).toBeGreaterThan(9_800);
    expect(questionMsLeft(s, at(seconds))).toBeLessThanOrEqual(10_100);
    expect(questionMsLeft(s, at(seconds + 4))).toBeLessThanOrEqual(6_100);
    expect(questionMsLeft(s, at(seconds + 60))).toBe(0);
    expect(canAnswer(s, at(seconds + 1))).toBe(true);
    expect(canAnswer(s, at(seconds + 60))).toBe(false);
  });

  it("locks an answer in, then shows the wrong answer with its result", () => {
    const tap: [number, (s: ClassState) => ClassAction][] = [
      [103.5, () => ({ type: "answer", roundId: "q1-concept-1-1", choice: 1, at: 0 })],
    ];
    expect(replay("bela", 103.9, tap).question?.answer).toMatchObject({ status: "sending", choice: 1 });
    const locked = replay("bela", 104.5, tap);
    expect(locked.question?.answer).toMatchObject({ status: "locked", choice: 1, refusal: null });
    expect(locked.question).toMatchObject({ answered: 2, people: 3 });
    expect(canAnswer(locked, at(104.5))).toBe(false);

    const shown = replay("bela", 107.44, tap);
    expect(shown.phase).toBe("reveal");
    expect(shown.question).toBeNull();
    expect(shown.reveal).toMatchObject({
      onShow: true, answer: { status: "locked", choice: 1 },
      body: { correct_index: 0, counts: [2, 1, 0], percent_correct: 67, fastest: { name: "Amit" } },
      result: { answered: true, correct: false, gained: 0, you: { points: 100, rank: 3 } },
    });
    expect(shown.reveal?.round?.prompt).toContain("A bus covers 100 kilometres");
    expect(replay("bela", 124).reveal?.onShow).toBe(false);
  });

  it("keeps the pause apart from the reveal", () => {
    expect(replay("amit", 109)).toMatchObject({ paused: true, oneMoment: false });
    expect(replay("amit", 116)).toMatchObject({ paused: false, oneMoment: false });
  });

  it("thanks for the quick guess until the board moves on", () => {
    expect(replay("bela", 73).reveal).toMatchObject({ onShow: true, body: { kind: "guess" }, result: { gained: 100, correct: null } });
    expect(replay("bela", 76).reveal?.onShow).toBe(false);
  });

  it("puts the leaderboard on show at the end of a topic, not after each question", () => {
    expect(replay("amit", 108).leaderboard.onShow).toBe(false);
    expect(replay("amit", 170).leaderboard.onShow).toBe(true);
    expect(replay("amit", 172).leaderboard.onShow).toBe(false);
  });

  it("gives the floor to chetan, and only to him", () => {
    const up = replay("chetan", 160);
    expect(up.hand).toEqual({ up: true, position: 1, asking: null });
    const turn = replay("chetan", 176);
    expect(turn.phase).toBe("doubts");
    expect(turn.floor).toMatchObject({ name: "Chetan", mine: { seconds: 25, said: false } });
    expect(turn.hand.up).toBe(false);
    const left = msUntil(turn, turn.floor.mine!.endsAtMs, at(176));
    expect(left).toBeGreaterThan(22_000);
    expect(left).toBeLessThan(25_000);
    expect(run(turn, { type: "floor_said", at: at(177) }).floor.mine?.said).toBe(true);
    expect(replay("amit", 176).floor).toEqual({ name: "Chetan", mine: null });
    const answered = replay("chetan", 181);
    expect(answered.floor).toEqual({ name: null, mine: null });
    expect(answered.doubts.answering).toMatchObject({ id: "d3", by: "Chetan" });
    expect(replay("chetan", 211).doubts.answering).toBeNull();
  });

  it("knows bela's own doubt and how many she has left", () => {
    const asked = replay("bela", 43);
    expect(asked.doubts.mine).toEqual(["d1"]);
    expect(asked.doubts.items.map((d) => [d.id, d.votes])).toEqual([["d1", 2], ["d2", 0]]);
    expect(doubtsLeft(asked)).toBe(2);
    expect(doubtsLeft(replay("bela", 195))).toBe(3); // answered: she can ask again
  });

  it("shows one moment through the whole handover, and nothing is lost or doubled", () => {
    const { handover_at_s: leaves, carried_on_at_s: back } = recording.moments;
    const before = replay("amit", leaves - 0.1);
    expect(before.oneMoment).toBe(false);
    const gone = replay("amit", leaves);
    expect(gone).toMatchObject({ oneMoment: true, paused: false, ended: null });
    expect(gone.oneMomentSince).toBe(at(leaves));
    expect(gone.you).toEqual(before.you);
    // the next server's snapshot, sent while she is not teaching yet
    const snap = replay("amit", 223.1);
    expect(snap).toMatchObject({ oneMoment: true, lastSeq: 100_074, snapshotNeeded: false });
    expect(snap.oneMomentSince).toBe(at(leaves));
    expect(snap.you).toMatchObject({ points: 1948, rank: 1 });
    expect(replay("amit", back)).toMatchObject({ oneMoment: false, oneMomentSince: null, phase: "teaching" });
    expect(replay("amit", 231).board.ops.map((o) => o.text)).toEqual(["time = distance / speed"]);
  });
});

describe("order of events", () => {
  it("drops a repeat and anything older", () => {
    const s = run(inClass(), ev({ type: "people", t: 1, seq: 11, count: 7 }));
    expect(s.people).toBe(7);
    const same = run(s, ev({ type: "people", t: 1, seq: 11, count: 9 }), ev({ type: "people", t: 1, seq: 4, count: 2 }));
    expect(same).toBe(s);
  });

  it("applies an event after a gap and asks for a snapshot, which settles it", () => {
    const s = run(inClass(), ev({ type: "people", t: 1, seq: 13, count: 7 }));
    expect(s).toMatchObject({ people: 7, lastSeq: 13, snapshotNeeded: true });
    const next = run(s, ev({ type: "people", t: 1, seq: 14, count: 8 }));
    expect(next.snapshotNeeded).toBe(true); // still not told what was missed
    expect(run(next, ev(snapshot({ seq: 14, people: 8 })))).toMatchObject({ snapshotNeeded: false, lastSeq: 14 });
  });

  it("drops a snapshot that arrives behind the events, and asks again", () => {
    const s = run(inClass(), { type: "event", event: question(), at: 5_000 }, { type: "answer", roundId: "q1", choice: 0, at: 6_000 });
    const behind = run(s, ev(snapshot({ seq: 10 })));
    // the question just opened, and the answer on its way, are not taken back
    expect(behind).toMatchObject({ lastSeq: 11, snapshotNeeded: true, question: { answer: { status: "sending" } } });
    expect(run(behind, ev(snapshot({ seq: 11 })))).toMatchObject({ snapshotNeeded: false });
  });

  it("takes lower numbers after a new connection: a class opened anew counts from 1 again", () => {
    const s = run(inClass(), { type: "connected", at: 1 }, ev(snapshot({ seq: 2, phase: "lobby" })));
    expect(s).toMatchObject({ lastSeq: 2, snapshotNeeded: false, phase: "lobby" });
  });

  it("needs a snapshot after a new connection and when the teacher's seat comes in", () => {
    expect(inClass().snapshotNeeded).toBe(false);
    expect(run(inClass(), { type: "connected", at: 1 }).snapshotNeeded).toBe(true);
    expect(run(inClass(), { type: "teacher_joined", at: 1 }).snapshotNeeded).toBe(true);
  });

  it("ignores an event it does not know", () => {
    expect(run(inClass(), ev({ type: "confetti", t: 1, seq: 11 }))).toMatchObject({ lastSeq: 11, phase: "teaching" });
  });
});

describe("one moment", () => {
  it("is turned on by the teacher's seat leaving, with no notice, and off only by the server", () => {
    const gone = run(inClass(), { type: "teacher_left", at: 9_000 });
    expect(gone).toMatchObject({ oneMoment: true, oneMomentSince: 9_000, paused: false });
    const waiting = run(
      gone, { type: "teacher_joined", at: 12_000 }, ev({ type: "people", t: 1, seq: 100_011, count: 3 }),
      ev(snapshot({ seq: 100_011, handover: true })),
    );
    expect(waiting).toMatchObject({ oneMoment: true, oneMomentSince: 9_000 });
    expect(run(waiting, ev({ type: "control", t: 1, seq: 100_012, paused: false, ending: false, handover: false })).oneMoment).toBe(false);
    // the same seat back (it was only a blip): its snapshot says so
    expect(run(gone, ev(snapshot())).oneMoment).toBe(false);
  });

  it("does not come on once the class is over", () => {
    const over = run(inClass(), ev({ type: "ended", t: 1, seq: 11, podium: [], people: 1, questions: 0, reason: "completed" }));
    expect(run(over, { type: "teacher_left", at: 1 }).oneMoment).toBe(false);
  });
});

describe("answers", () => {
  const asked = () => run(inClass(), { type: "event", event: question(), at: 5_000 });
  const answered = () => run(asked(), { type: "answer", roundId: "q1", choice: 0, at: 6_000 });
  const ack = (status: string, more = {}): ClassAction =>
    ({ type: "event", event: { type: "quiz_ack", t: 6_100, round_id: "q1", status, ...more } as ClassEvent, at: 6_100 });

  it("shows what the teacher holds when the answer was in already", () => {
    expect(run(answered(), ack("duplicate", { choice: 1, text: null })).question?.answer).toMatchObject({ status: "locked", choice: 1 });
    // a word about a resend never unlocks it
    expect(run(answered(), ack("ok", { choice: 0 }), ack("late")).question?.answer.status).toBe("locked");
  });

  it("says when it came too late, and lets an invalid one be tried again", () => {
    const late = run(answered(), ack("late"));
    expect(late.question?.answer).toMatchObject({ status: "refused", refusal: "late" });
    expect(canAnswer(late, 6_200)).toBe(false);
    const invalid = run(answered(), ack("invalid"));
    expect(canAnswer(invalid, 6_200)).toBe(true);
    expect(run(invalid, { type: "answer", roundId: "q1", choice: 1, at: 6_300 }).question?.answer).toMatchObject({ status: "sending", choice: 1 });
  });

  it("cannot be changed, given twice, or given to another question", () => {
    const s = answered();
    expect(run(s, { type: "answer", roundId: "q1", choice: 1, at: 6_050 })).toBe(s);
    expect(run(asked(), { type: "answer", roundId: "q0", choice: 1, at: 6_050 }).question?.answer.status).toBe("none");
  });

  it("an answer whose ack never came is settled by the result", () => {
    const closed = run(answered(), ev({ type: "quiz_close", t: 1, seq: 12, round_id: "q1", void: false }));
    expect(closed.question).toMatchObject({ closed: true, answer: { status: "refused", refusal: "late" } });
    const reveal = {
      type: "quiz_reveal", t: 1, seq: 13, round_id: "q1", kind: "mcq", answered: 1, people: 1, counts: [1, 0], correct_index: 0,
      correct_text: "4", percent_correct: 100, fastest: null,
    };
    const result = { type: "quiz_result", t: 1, round_id: "q1", answered: true, correct: false, gained: 0, hint: "Count on two.", you: null };
    const s = run(closed, ev(reveal), ev(result));
    expect(s.reveal).toMatchObject({ answer: { status: "locked", choice: 0 }, result: { hint: "Count on two." } });
  });

  it("can be answered while staff have paused the class: the clock of an open question runs on", () => {
    const paused = run(asked(), ev({ type: "control", t: 1, seq: 12, paused: true, ending: false, handover: false }));
    expect(paused.paused).toBe(true);
    expect(canAnswer(paused, 6_000)).toBe(true);
    const gone = run(asked(), { type: "teacher_left", at: 6_000 });
    expect(canAnswer(gone, 6_000)).toBe(false);
  });

  it("a void question disappears with no reveal and can be asked again under the same id", () => {
    const s = run(answered(), { type: "event", event: { type: "quiz_close", t: 6_500, seq: 12, round_id: "q1", void: true }, at: 6_500 });
    expect(s).toMatchObject({ question: null, reveal: null, voided: { roundId: "q1" } });
    const again = run(s, { type: "event", event: question({ seq: 13, opens_at_ms: 20_000, closes_at_ms: 30_000 }), at: 20_000 });
    expect(again).toMatchObject({ voided: null, question: { answer: { status: "none" } } });
    expect(canAnswer(again, 21_000)).toBe(true);
    expect(run(s, { type: "tick", at: 20_000 }).voided).toBeNull();
  });

  it("a snapshot brings back the open question with the answer the teacher holds", () => {
    const { type, t, seq, ...round } = question();
    expect([type, typeof t, typeof seq]).toEqual(["quiz_open", "number", "number"]);
    const s = inClass({ phase: "quiz", round: { ...round, your_choice: 1, your_text: null, locked: true } });
    expect(s.question?.answer).toMatchObject({ status: "locked", choice: 1 });
    // an answer on its way survives a snapshot that has not got it yet
    const sending = run(answered(), ev(snapshot({ seq: 11, phase: "quiz", round: { ...round, your_choice: null, your_text: null, locked: false } })));
    expect(sending.question?.answer).toMatchObject({ status: "sending", choice: 0 });
    // ... but not the same id opened at another time
    const other = run(answered(), ev(snapshot({ seq: 11, phase: "quiz", round: { ...round, opens_at_ms: 1, your_choice: null, your_text: null, locked: false } })));
    expect(other.question?.answer.status).toBe("none");
  });
});

describe("the board follows the teacher", () => {
  const ops = [
    { op: "heading", id: "a", text: "Speed", say_index: 0 }, { op: "text", id: "b", text: "distance", say_index: 1 },
    { op: "text", id: "c", text: "time", say_index: 3 },
  ];
  const board = (seq: number, more: object) => ev({ type: "board", t: 1, seq, clear: false, ops, topic_id: "t1", concept_id: "c1", ...more });
  const say = (seq: number, concept_id: string | null, index: number, count: number) =>
    ev({ type: "say", t: 1, seq, text: `line ${index}`, index, count, concept_id });
  const ids = (s: ClassState) => s.board.ops.map((o) => o.id);

  it("writes each element with its sentence and the rest when the explanation is over", () => {
    const { revealKey } = inClass().board;
    let s = run(inClass(), board(11, {}));
    expect(ids(s)).toEqual(["a"]);
    expect(whiteboardProps(s)).toMatchObject({ sentence: 0, focusIds: ["a"], revealKey, liveOps: [] });
    s = run(s, say(12, "c1", 0, 2));
    expect(ids(s)).toEqual(["a", "b"]);
    expect(whiteboardProps(s)).toMatchObject({ sentence: 1, focusIds: ["b"] });
    const done = run(s, say(13, null, 0, 1));
    expect(ids(done)).toEqual(["a", "b", "c"]);
    expect(whiteboardProps(done)).toMatchObject({ focusIds: [], revealKey: revealKey + 1 });
  });

  it("starts empty on a new topic and keeps what is there otherwise", () => {
    const s = run(inClass(), board(11, {}), board(12, { concept_id: "c2", ops: [{ op: "text", id: "d", say_index: 0 }] }));
    expect(ids(s)).toEqual(["a", "b", "c", "d"]);
    const wiped = run(s, board(13, { clear: true, ops: [], topic_id: "t2", concept_id: null }));
    expect(ids(wiped)).toEqual([]);
    expect(wiped.board.key).not.toBe(s.board.key);
  });

  it("writes elements tied to no sentence one by one", () => {
    const s = classReducer(inClass(), {
      type: "event", at: 6_000,
      event: { type: "board", t: 1, seq: 11, clear: false, topic_id: "t1", concept_id: null, ops: [{ op: "text", text: "x" }, { op: "text", text: "y" }] },
    });
    expect(ids(s)).toEqual(["el-0"]);
    expect(whiteboardProps(s).sentence).toBeNull();
    expect(run(s, { type: "tick", at: 6_000 + WRITE_EVERY_MS - 1 })).toBe(s);
    expect(ids(run(s, { type: "tick", at: 6_000 + WRITE_EVERY_MS }))).toEqual(["el-0", "el-1"]);
  });

  it("a snapshot shows the whole board, but leaves one that is up to date alone", () => {
    const s = run(inClass(), board(11, {}));
    const same = run(s, ev(snapshot({ seq: 11, board: { topic_id: "t1", ops } })));
    expect(same.board).toBe(s.board); // the writing goes on where it was
    const more = run(s, ev(snapshot({ seq: 12, board: { topic_id: "t1", ops: [...ops, { op: "text", id: "z" }] } })));
    expect(ids(more)).toEqual(["a", "b", "c", "z"]);
    expect(more.board.key).toBe(s.board.key);
    const other = run(s, ev(snapshot({ seq: 12, board: { topic_id: "t9", ops: [{ op: "text", id: "z" }] } })));
    expect(ids(other)).toEqual(["z"]);
    expect(other.board.key).not.toBe(s.board.key);
  });
});

describe("the rest", () => {
  it("reads the server clock from the quickest message", () => {
    const s = run(
      initialClassState(), { type: "clock", serverMs: 10_000, at: 1_300 }, { type: "clock", serverMs: 11_000, at: 2_050 },
      { type: "clock", serverMs: 12_000, at: 4_000 },
    );
    expect(serverNow(s, 5_000)).toBe(5_000 + 8_950);
  });

  it("notices a doubt the teacher did not take", () => {
    const s = run(inClass(), { type: "doubt", text: "Why?", ref: "k1", at: 5_900 }, { type: "doubt_left", ref: "k1", at: 6_000 });
    expect(run(s, { type: "tick", at: 8_000 }).doubts.outgoing?.status).toBe("sending");
    expect(run(s, { type: "tick", at: 13_000 }).doubts.outgoing?.status).toBe("not_taken");
    expect(run(s, ev({ type: "doubt_ack", t: 1, id: "d1" })).doubts).toMatchObject({ mine: ["d1"], outgoing: { status: "sent" } });
  });

  it("follows a doubt until it has been looked at, and never takes word of an earlier one for the last", () => {
    const ack = (id: string, state: string) => ev({ type: "doubt_ack", t: 1, id, state });
    const first = run(inClass(), { type: "doubt", text: "Why?", at: 6_000 }, ack("d1", "waiting"));
    expect(first.doubts).toMatchObject({ mine: ["d1"], outgoing: { id: "d1", status: "waiting" } });
    expect(run(first, ack("d1", "held")).doubts.outgoing?.status).toBe("held");
    expect(run(first, ack("d1", "shown")).doubts).toMatchObject({ mine: ["d1"], outgoing: { status: "sent" } });
    // a second one is on its way when the first has been looked at
    const second = run(first, { type: "doubt", text: "How?", ref: "k2", at: 7_000 }, { type: "doubt_left", ref: "k2", at: 7_000 }, ack("d1", "shown"));
    expect(second.doubts.outgoing).toMatchObject({ text: "How?", status: "sending" });
    expect(run(second, { type: "tick", at: 14_000 }).doubts.outgoing?.status).toBe("not_taken");
    expect(run(second, ack("d2", "waiting")).doubts).toMatchObject({ mine: ["d1", "d2"], outgoing: { id: "d2", status: "waiting" } });
    // the same words again: the teacher answers with the doubt she has
    expect(run(first, { type: "doubt", text: "why? ", at: 7_000 }, ack("d1", "waiting")).doubts.outgoing?.status).toBe("waiting");
  });

  it("an answer to a doubt ends a turn whose end was missed", () => {
    const s = run(
      inClass({ phase: "doubts" }), ev({ type: "floor", t: 1, seq: 11, state: "given", name: "Chetan" }),
      ev({ type: "doubt_answer", t: 1, seq: 13, id: "d1", question: "Why?", by: "Chetan", text: "Because." }),
    );
    expect(s).toMatchObject({ floor: { name: null, mine: null }, doubts: { answering: { id: "d1" } } });
  });

  it("the thanks for a quick guess goes when the next explanation begins with nothing to write", () => {
    const guess = {
      type: "quiz_reveal", t: 1, seq: 11, round_id: "g1", kind: "guess", answered: 1, people: 1, counts: [], correct_index: null,
      correct_text: null, percent_correct: null, fastest: null,
    };
    const say = (seq: number, concept_id: string | null) => ev({ type: "say", t: 1, seq, text: "x", index: 0, count: 1, concept_id });
    const thanks = run(inClass(), ev(guess), say(12, null));
    expect(thanks.reveal?.onShow).toBe(true);
    expect(run(thanks, say(13, "c1")).reveal?.onShow).toBe(false);
  });

  it("counts the same words as a vote for the doubt that is there already", () => {
    const item = { id: "d1", text: "Why?", by: "Amit", votes: 0, spoken: false, answered: false };
    const s = run(inClass({ doubts: [item] }), { type: "doubt", text: "why", at: 6_000 }, ev({ type: "doubt_ack", t: 1, id: "d1" }));
    expect(s.doubts).toMatchObject({ mine: [], voted: ["d1"] });
  });

  it("keeps what only this device knows through a snapshot", () => {
    const before = run(
      inClass(), ev({ type: "doubt_ack", t: 1, id: "d1" }), { type: "upvote", doubtId: "d2", at: 1 }, { type: "doubt", text: "How?", at: 1 },
    );
    const own = [{ id: "d1", text: "Why?", state: "shown" as const }];
    const s = run(before, ev(snapshot({ my_doubts: own })));
    expect(s.doubts).toMatchObject({ mine: ["d1"], voted: ["d2"], outgoing: { text: "How?", status: "sending", id: null } });
    // a recording made before the teacher listed a learner's own doubts: what this device knows stands
    const old: Partial<SnapshotEvent> = snapshot();
    delete old.my_doubts;
    expect(run(before, ev(old)).doubts).toMatchObject({ mine: ["d1"], voted: ["d2"], outgoing: { text: "How?" } });
  });

  it("learns its own open doubts again from a snapshot, as after a reload", () => {
    const item = { id: "d1", text: "Why is g 9.8?", by: "Bela", votes: 2, spoken: false, answered: false };
    const own = [
      { id: "d1", text: "Why is g 9.8?", state: "shown" as const }, { id: "d4", text: "is this in the test", state: "held" as const },
    ];
    const s = inClass({ doubts: [item], my_doubts: own });
    expect(s.doubts.mine).toEqual(["d1", "d4"]);
    expect(s.doubts.asked).toEqual({ d1: "Why is g 9.8?", d4: "is this in the test" });
    expect(doubtsLeft(s)).toBe(1);
    // where the newest one stands is said under the box
    expect(s.doubts.outgoing).toMatchObject({ id: "d4", text: "is this in the test", status: "held" });
    expect(inClass({ my_doubts: [{ id: "d7", text: "x?", state: "waiting" }] }).doubts.outgoing?.status).toBe("waiting");
    expect(inClass({ my_doubts: [{ id: "d7", text: "x?", state: "shown" }] }).doubts.outgoing?.status).toBe("sent");
    expect(inClass().doubts.outgoing).toBeNull();
    // one answered or taken off while this device was away is no longer one of the three
    const later = run(s, ev(snapshot({ seq: 20, doubts: [], my_doubts: [own[1]!] })));
    expect(later.doubts.mine).toEqual(["d4"]);
    expect(doubtsLeft(later)).toBe(2);
    // ... but one still on the room's list stays this learner's own (answered, it is listed until question time is over)
    const answered = run(s, ev(snapshot({ seq: 20, doubts: [{ ...item, answered: true }], my_doubts: [own[1]!] })));
    expect(answered.doubts.mine).toEqual(["d1", "d4"]);
  });

  it("a snapshot says where the doubt sent last stands, and never loses the one just sent", () => {
    // the teacher's word about it was lost: the snapshot has it, under the same words
    const sent = run(inClass(), { type: "doubt", text: "How fast is light?", at: 6_000 });
    const found = run(sent, ev(snapshot({ seq: 11, my_doubts: [{ id: "d9", text: "how fast is light? ", state: "waiting" }] })));
    expect(found.doubts).toMatchObject({ mine: ["d9"], outgoing: { id: "d9", status: "waiting", text: "How fast is light?" } });
    expect(run(found, ev(snapshot({ seq: 12, my_doubts: [{ id: "d9", text: "How fast is light?", state: "held" }] }))).doubts.outgoing)
      .toMatchObject({ id: "d9", status: "held" });
    // a snapshot made before the doubt reached the teacher arrives after her word about it
    const acked = run(sent, ev({ type: "doubt_ack", t: 1, id: "d9", state: "waiting" }), ev(snapshot({ seq: 10 })));
    expect(acked.doubts).toMatchObject({ mine: ["d9"], outgoing: { id: "d9", status: "waiting" } });
    // another learner's words are not taken for this one's
    const other = run(sent, ev(snapshot({ seq: 11, my_doubts: [{ id: "d2", text: "Something else", state: "shown" }] })));
    expect(other.doubts).toMatchObject({ mine: ["d2"], outgoing: { id: null, status: "sending" } });
  });

  it("after the end nothing brings the class back on this device, and the ending and the report still come", () => {
    const progress = snapshot().progress;
    // the last `phase` comes before the ending itself
    const closing = run(inClass(), ev({ type: "phase", t: 9_000, seq: 11, phase: "ended", progress }));
    expect(closing).toMatchObject({ phase: "ended", ended: null });
    const over = run(closing, ev({
      type: "ended", t: 9_000, seq: 12, podium: [{ rank: 1, name: "Amit", points: 10 }], people: 3, questions: 2, reason: "rescheduled",
    }));
    expect(over.ended).toMatchObject({ reason: "rescheduled", people: 3 });
    // the class is made afresh at its new time: none of that is this visit's
    const after = run(
      over,
      ev({ type: "phase", t: 9_500, seq: 100_001, phase: "lobby", progress, starts_at_ms: 99_000 }),
      ev(snapshot({ seq: 100_002, phase: "teaching" })),
      ev(question({ seq: 100_003 })),
      ev({ type: "control", t: 9_600, seq: 100_004, paused: true, ending: false, handover: true }),
      ev({ type: "doubt_ack", t: 9_700, id: "d1", state: "shown" }),
    );
    expect(after).toEqual(over);
    // her goodbye is said after the ending: it is still heard, and nothing else of the class comes back with it
    const goodbye = run(over, ev({ type: "say", t: 9_400, seq: 13, text: "Well done, everyone.", concept_id: null, index: 0, count: 1 }));
    expect(goodbye).toMatchObject({ phase: "ended", caption: { text: "Well done, everyone." }, question: null });
    const report = {
      type: "report", t: 9_800, name: "Amit Shah", points: 10, rank: 1, of: 3, correct: 2, answered: 2, questions: 2, best_streak: 2,
      weak: [], present_ms: 60_000, joined_ms: 1_000,
    };
    expect(run(after, ev(report))).toMatchObject({ phase: "ended", report: { points: 10, rank: 1 }, ended: { reason: "rescheduled" } });
  });

  it("keeps a turn to speak through a snapshot, and ends one whose end was missed", () => {
    const turn = run(inClass({ phase: "doubts" }), { type: "event", event: { type: "floor_yours", t: 6_000, seconds: 25 }, at: 6_000 });
    expect(run(turn, { type: "event", event: snapshot({ phase: "doubts" }), at: 7_000 }).floor.mine).not.toBeNull();
    expect(run(turn, { type: "tick", at: 30_000 }).floor.mine).not.toBeNull();
    expect(run(turn, { type: "tick", at: 36_000 }).floor.mine).toBeNull();
  });

  it("keeps the server's word on whether any of the class was taught", () => {
    const ended = { type: "ended", t: 9_000, seq: 11, podium: [], people: 2, questions: 0, reason: "cancelled" };
    // an `ended` event says so itself; one that does not leaves it open
    expect(run(inClass(), ev({ ...ended, given: false })).ended).toMatchObject({ reason: "cancelled", given: false });
    expect(run(inClass(), ev({ ...ended, given: true })).ended?.given).toBe(true);
    expect(run(inClass(), ev(ended)).ended?.given).toBeNull();
    expect(run(inClass(), ev({ ...ended, given: "yes" })).ended?.given).toBeNull();
    // the door's word, when no `ended` event came
    expect(run(inClass(), { type: "over", reason: "cancelled", given: true, at: 1 }).ended).toMatchObject({ reason: "cancelled", given: true });
    expect(run(inClass(), { type: "over", reason: null, at: 1 }).ended?.given).toBeNull();
    // the report's word comes last and stands; a report that does not say leaves what was known
    const report = recording.http.my_report_after_the_class.bela.body as unknown as MyClassReport;
    const told = run(inClass(), { type: "over", reason: null, at: 1 }, { type: "report", report: { ...report, given: true }, at: 2 });
    expect(told.ended?.given).toBe(true);
    const { given: _unsaid, ...silent } = { ...report, given: undefined };
    expect(run(inClass(), ev({ ...ended, given: false }), { type: "report", report: silent as MyClassReport, at: 2 }).ended?.given).toBe(false);
  });

  it("fetches the ending when no `ended` event came", () => {
    const report = recording.http.my_report_after_the_class.bela.body as unknown as MyClassReport;
    const s = run(inClass({ handover: true }), { type: "over", reason: "completed", at: 1 }, { type: "report", report, at: 2 });
    expect(s).toMatchObject({ phase: "ended", oneMoment: false, report: { points: 100, rank: 3 }, ended: { questions: 4, reason: "completed" } });
    expect(s.ended?.podium).toHaveLength(3);
    const live = recording.http.my_report_while_live.body as unknown as MyClassReport;
    expect(run(inClass(), { type: "report", report: live, at: 1 }).phase).toBe("teaching");
  });

  it("lets reactions fade", () => {
    const s = run(inClass(), { type: "event", event: { type: "reactions", t: 1, seq: 11, counts: { "👏": 2 } }, at: 6_000 });
    expect(s.reactions).toHaveLength(1);
    expect(run(s, { type: "tick", at: 11_000 }).reactions).toHaveLength(0);
  });
});

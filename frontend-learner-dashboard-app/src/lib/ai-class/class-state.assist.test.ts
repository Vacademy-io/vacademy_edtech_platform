import { describe, expect, it } from "vitest";

import { classReducer, initialClassState, type ClassAction, type ClassState } from "./class-state";
import type { ClassEvent, DeskEvent, SnapshotEvent } from "./protocol";

const snapshot = (over: Partial<SnapshotEvent> = {}): SnapshotEvent => ({
  type: "snapshot", t: 5_000, server_ms: 5_000, seq: 10, phase: "teaching",
  progress: { topic_index: 0, topic_count: 1, topic_title: "Speed", done: 0, total: 2, percent: 0 },
  starts_at_ms: 1_000, class: { id: "c", title: "Speed", teacher_name: "Riya", language: "en" },
  board: { topic_id: "t1", ops: [] }, caption: null, round: null, reveal: null,
  you: { points: 0, streak: 0, rank: 1, of: 1, correct: 0, answered: 0 },
  leaderboard: [], doubts: [], my_doubts: [], people: 1, hand: false, staff: false, paused: false, handover: false, ...over,
});
const inClass = (over: Partial<SnapshotEvent> = {}) =>
  classReducer(initialClassState(), { type: "event", event: snapshot(over), at: 5_000 });
const ev = (event: unknown, at = 6_000): ClassAction => ({ type: "event", event: event as ClassEvent, at });
const run = (state: ClassState, ...actions: ClassAction[]) => actions.reduce(classReducer, state);
const control = (seq: number, over: object = {}) => ({ type: "control", t: 6_000, seq, paused: false, ending: false, ...over });
const RAVI = { identity: "u_ravi", name: "Ravi", camera: true };
const desk: DeskEvent = {
  type: "desk", t: 6_000, doubts: [{ id: "d1", text: "Why?", by: "Amit", votes: 2, state: "held", spoken: false }], doubts_open: 1,
  hands: [{ identity: "u_a", name: "Amit" }], hands_up: 1, people: 12, staff: 1, questions_waiting: 0, step: { can_jump: true },
};

describe("a member of staff in the class", () => {
  it("is known from the snapshot: who runs it, whether it waits, and who is speaking", () => {
    expect(inClass()).toMatchObject({ assistant: false, waiting: false, speaker: null, desk: null });
    const s = inClass({ phase: "lobby", staff: true, assistant: true, waiting: true, speaker: RAVI });
    expect(s).toMatchObject({ assistant: true, staff: true, waiting: true, speaker: RAVI });
  });

  it("names a speaker only when it is a person's seat, never the teacher's or the face's", () => {
    for (const identity of ["teacher", "spatius-avatar-agent", "", 7]) {
      expect(inClass({ speaker: { ...RAVI, identity } as never }).speaker).toBeNull();
      expect(run(inClass(), ev(control(11, { speaker: { ...RAVI, identity } }))).speaker).toBeNull();
    }
  });

  it("follows the floor as it is taken, changed and handed back", () => {
    const taken = run(inClass(), ev(control(11, { speaker: RAVI })));
    expect(taken.speaker).toEqual(RAVI);
    // The same speaker said again is the same object: nothing downstream starts over.
    expect(run(taken, ev(control(12, { speaker: { ...RAVI } }))).speaker).toBe(taken.speaker);
    expect(run(taken, ev(control(12, { speaker: { ...RAVI, camera: false } }))).speaker).toEqual({ ...RAVI, camera: false });
    expect(run(taken, ev(control(12, { speaker: null }))).speaker).toBeNull();
    expect(run(taken, ev(control(12))).speaker).toBeNull();
  });

  it("stops waiting when the class is started, and drops the speaker when it ends", () => {
    const waiting = inClass({ phase: "lobby", waiting: true });
    expect(run(waiting, ev(control(11, { waiting: false }))).waiting).toBe(false);
    const ending = run(inClass({ speaker: RAVI }), ev(control(11, { ending: true, waiting: true, speaker: RAVI })));
    expect(ending).toMatchObject({ speaker: null, waiting: false, ending: true });
    const over = run(inClass({ speaker: RAVI, waiting: true }), { type: "over", reason: "ended_by_staff", at: 7_000 });
    expect(over).toMatchObject({ speaker: null, waiting: false, phase: "ended" });
  });

  it("keeps the desk for whoever runs the class, and for nobody else", () => {
    expect(run(inClass(), ev(desk)).desk).toBeNull();
    expect(run(inClass({ assistant: true }), ev(desk)).desk).toEqual(desk);
  });

  it("knows who looks at the learners' photos, until nobody does or the class is over", () => {
    const watched = { to: ["u_asha"], every_s: 20, spread_s: 2 };
    expect(inClass().watched).toBeNull();
    expect(inClass({ watched }).watched).toEqual(watched);
    const looked = run(inClass(), ev({ type: "watched", t: 1, seq: 11, ...watched }));
    expect(looked.watched).toEqual(watched);
    expect(run(looked, ev({ type: "watched", t: 1, seq: 12, to: [] })).watched).toBeNull();
    expect(run(looked, { type: "over", reason: null, at: 7_000 }).watched).toBeNull();
    // Nonsense names nobody: a photo sent to no seat would go to every seat.
    expect(run(looked, ev({ type: "watched", t: 1, seq: 12, to: ["", 7] })).watched).toBeNull();
  });

  it("shows what the teacher answered to a request for a few seconds", () => {
    const refused = run(inClass({ assistant: true }), ev({ type: "control_refused", t: 1, action: "take_floor", reason: "someone_is_speaking" }, 6_000));
    expect(refused.controlNote).toEqual({ action: "take_floor", reason: "someone_is_speaking", at: 6_000 });
    expect(run(refused, { type: "tick", at: 11_000 }).controlNote).not.toBeNull();
    expect(run(refused, { type: "tick", at: 12_500 }).controlNote).toBeNull();
    const done = run(inClass({ assistant: true }), ev({ type: "control_done", t: 1, action: "ask_now", waiting: 1 }));
    expect(done.controlNote).toMatchObject({ action: "ask_now", reason: null });
  });
});

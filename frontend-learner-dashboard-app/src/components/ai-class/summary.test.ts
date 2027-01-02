import { describe, expect, it } from "vitest";

import type { ClassReport, ClassSummary } from "@/lib/ai-class/protocol";

import { summaryView } from "./summary";

const result = (present_ms: number): ClassReport => ({
  points: 0, rank: 1, of: 1, correct: 0, answered: 0, questions: 2, best_streak: 0, weak: [], present_ms, joined_ms: null,
});
const summary: ClassSummary = {
  state: "ended", started_at_ms: 1_000, ended_at_ms: 601_000, live_ms: 60_000,
  progress: { topic_index: 2, topic_count: 7, topic_title: "Quick check" },
  topics: [{ title: "Force", taught: "all" }],
  learners: [
    { user_id: "a", name: "Amit", result: result(500_000) }, { user_id: "b", name: "Bela", result: result(299_000) },
    { user_id: "c", name: "Chetan", result: null },
  ],
  rounds: [
    { round_id: "g", prompt: "Guess", graded: false, answered: 5, correct: 5 },
    { round_id: "1", prompt: "One", graded: true, answered: 4, correct: 1 },
    { round_id: "2", prompt: "Two", graded: true, answered: 4, correct: 4 },
    { round_id: "3", prompt: "Three", graded: true, answered: 0, correct: 0 },
  ],
  doubts: [
    { id: "1", text: "a", by_name: "Amit", votes: 0, answered: false }, { id: "2", text: "b", by_name: "Bela", votes: 3, answered: false },
    { id: "3", text: "c", by_name: "Bela", votes: 9, answered: true }, { id: "4", text: "d", by_name: "X", votes: 0, answered: false, held: true },
    { id: "5", text: "e", by_name: "X", votes: 0, answered: false, removed: true },
  ],
};

describe("the summary of a class", () => {
  it("counts who stayed, the marked answers, and what is still open", () => {
    const view = summaryView(summary);
    expect(view).toMatchObject({ came: 3, stayed: 1, lengthMs: 600_000, liveMs: 60_000, right: 63, asked: 4, stoppedAt: null });
    expect(view.open.map((d) => d.id)).toEqual(["2", "1"]);
    // Quick guesses are not marked. Only a question most got wrong is to be gone over; one nobody answered says nothing.
    expect(view.rounds.map((r) => [r.id, r.weak])).toEqual([["1", true], ["2", false], ["3", false]]);
  });

  it("says where an older class stopped, whose topics were not kept, and holds nothing it does not know", () => {
    const older = summaryView({ ...summary, topics: null, live_ms: null, rounds: [] });
    expect(older).toMatchObject({ liveMs: null, right: null, topics: [], stoppedAt: { topic: 3, count: 7, title: "Quick check" } });
    expect(summaryView({ state: "ended" })).toMatchObject({ came: 0, stayed: 0, lengthMs: 0, open: [], learners: [], stoppedAt: null });
  });
});

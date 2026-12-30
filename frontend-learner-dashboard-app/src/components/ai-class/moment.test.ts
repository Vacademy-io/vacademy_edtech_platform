import { describe, expect, it } from "vitest";

import recording from "@/lib/ai-class/__fixtures__/class-events.json";
import { classReducer, initialClassState } from "@/lib/ai-class/class-state";
import type { ClassEvent } from "@/lib/ai-class/protocol";

import { pauseWaits, scoreRows, stageMoment, waitingDoubts } from "./moment";

const seatAt = (seat: "bela" | "chetan", seconds: number) => {
  const events = recording.seats[seat].events as unknown as [number, ClassEvent][];
  return events
    .filter(([at]) => at <= seconds)
    .reduce((state, [, event]) => classReducer(state, { type: "event", event, at: "t" in event ? event.t : 0 }), initialClassState());
};

describe("what has the stage, in the recorded class", () => {
  it.each([
    [1, "settling"],
    [20, "lobby"],
    [40, "board"],
    [64, "question"],
    [72, "thanks"],
    [80, "board"],
    [103, "question"],
    [109, "reveal"],
    [170, "leaderboard"],
    [173, "doubts"],
    [185, "doubts"],
    [215, "board"],
  ])("at %s s it is the %s", (seconds, moment) => {
    expect(stageMoment(seatAt("bela", seconds))).toBe(moment);
  });

  it("gives the stage to the learner whose turn it is, and only to them", () => {
    expect(stageMoment(seatAt("chetan", 175))).toBe("my_turn");
    expect(stageMoment(seatAt("bela", 175))).toBe("doubts");
    expect(stageMoment(seatAt("chetan", 181))).toBe("doubts");
  });
});

describe("a pause by staff", () => {
  it("never covers a question whose clock is running, or a turn to speak", () => {
    expect(pauseWaits(seatAt("bela", 103))).toBe(true);
    expect(pauseWaits(seatAt("chetan", 175))).toBe(true);
    for (const seconds of [20, 80, 109, 173]) expect(pauseWaits(seatAt("bela", seconds))).toBe(false);
  });
});

describe("waitingDoubts", () => {
  it("drops a doubt as soon as it is answered, though the list still has it", () => {
    const { doubts } = seatAt("bela", 185);
    expect(doubts.items.map((d) => d.id)).toContain("d3");
    expect(waitingDoubts(doubts).map((d) => d.id)).toEqual(["d1", "d2"]);
  });
});

describe("scoreRows", () => {
  const top = [
    { rank: 1, name: "Amit", points: 900, streak: 2 },
    { rank: 2, name: "Amit", points: 700, streak: 0 },
  ];
  const you = { points: 700, streak: 0, rank: 2, of: 40, correct: 1, answered: 2 };

  it("marks the learner's own row among the first ones", () => {
    const { rows, own } = scoreRows(top, you, "Amit Shah");
    expect(rows.map((r) => r.me)).toEqual([false, true]);
    expect(own).toBeNull();
  });

  it("adds the learner's own row when they are further down", () => {
    const { rows, own } = scoreRows(top, { ...you, points: 100, rank: 17 }, "Bela Rao");
    expect(rows.some((r) => r.me)).toBe(false);
    expect(own).toMatchObject({ rank: 17, name: "Bela", points: 100, me: true });
  });

  it("goes by the name the class calls them by, where that is not the one they came with", () => {
    const hidden = [{ rank: 1, name: "Learner 7", points: 900, streak: 2 }, { rank: 2, name: "Learner 12", points: 700, streak: 0 }];
    expect(scoreRows(hidden, { ...you, name: "Learner 12" }, "Amit Shah").rows.map((r) => r.me)).toEqual([false, true]);
    expect(scoreRows(hidden, { ...you, points: 100, rank: 17, name: "Learner 30" }, "Bela Rao").own).toMatchObject({ rank: 17, name: "Learner 30" });
  });

  it("has no own row for staff or before anyone is ranked", () => {
    expect(scoreRows(top, null, null).own).toBeNull();
    expect(scoreRows([], { ...you, rank: null }, "Amit").own).toBeNull();
  });
});

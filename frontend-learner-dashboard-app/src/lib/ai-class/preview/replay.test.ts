import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import recording from "../__fixtures__/class-events.json";
import { questionMsLeft } from "../class-state";
import { readPreviewHash, type ReplaySettings } from "./hash";
import { ReplayController, type Recording } from "./replay";

const settings = (over: Partial<ReplaySettings> = {}): ReplaySettings => ({
  mode: "replay", seat: "bela", speed: 1, from: 0, door: null, answers: true, ...over,
});
const replay = (over: Partial<ReplaySettings> = {}) => {
  const it = new ReplayController(recording as unknown as Recording, settings(over));
  it.start();
  return it;
};

describe("the address of the preview", () => {
  it("reads the replay form", () => {
    expect(readPreviewHash("#mode=replay&seat=chetan&speed=4&from=30")).toEqual(settings({ seat: "chetan", speed: 4, from: 30 }));
    expect(readPreviewHash("")).toEqual(settings({ seat: "amit" }));
    expect(readPreviewHash("#seat=nobody&speed=0&from=x")).toEqual(settings({ seat: "amit" }));
  });

  it("reads the live form, and says when something is missing", () => {
    expect(readPreviewHash("#mode=live&api=http://127.0.0.1:8792&user=amit|LEARNER|Amit%20Shah&schedule=ss-1&autojoin=1")).toEqual({
      mode: "live", api: "http://127.0.0.1:8792", user: "amit|LEARNER|Amit Shah", schedule: "ss-1", autojoin: true,
    });
    expect(readPreviewHash("#mode=live&user=a")).toBeNull();
  });
});

describe("the replayed class", () => {
  beforeEach(() => void vi.useFakeTimers());
  afterEach(() => void vi.useRealTimers());

  it("starts from a given second with everything before it in place", () => {
    const c = replay({ from: 109 }).get();
    expect(c.stage).toBe("in");
    expect(c.myName).toBe("Bela Rao");
    expect(c.state.reveal).toMatchObject({ onShow: true, result: { correct: false }, answer: { choice: 1, status: "locked" } });
  });

  it("moves at the chosen speed, and its clock with it", async () => {
    const r = replay({ from: 101, speed: 4 });
    expect(r.get().state.question).toBeNull();
    await vi.advanceTimersByTimeAsync(250);
    const { state } = r.get();
    expect(state.question?.round.number).toBe(1);
    const left = questionMsLeft(state, r.get().serverNow() - state.clockOffset);
    expect(left).toBeGreaterThan(8_500);
    expect(left).toBeLessThanOrEqual(10_000);
    await vi.advanceTimersByTimeAsync(500);
    expect(left - questionMsLeft(r.get().state, r.get().serverNow() - r.get().state.clockOffset)).toBeGreaterThan(1_800);
  });

  it("takes an answer given here, and marks it", async () => {
    const r = replay({ from: 101.5 });
    r.get().answer({ choice: 0 });
    expect(r.get().state.question?.answer.status).toBe("sending");
    await vi.advanceTimersByTimeAsync(400);
    expect(r.get().state.question?.answer).toMatchObject({ status: "locked", choice: 0 });
    await vi.advanceTimersByTimeAsync(6_000);
    expect(r.get().state.reveal).toMatchObject({ answer: { choice: 0 }, result: { correct: true } });
  });

  it("leaves the recorded answers out when asked to", async () => {
    const r = replay({ from: 101.5, answers: false });
    await vi.advanceTimersByTimeAsync(4_000);
    expect(r.get().state.question?.answer.status).toBe("none");
    await vi.advanceTimersByTimeAsync(3_000);
    expect(r.get().state.reveal?.result).toMatchObject({ answered: false, gained: 0 });
  });

  it("takes a doubt and a vote without looking like a missed event", async () => {
    const r = replay({ from: 50 });
    r.get().askDoubt("What is velocity?");
    r.get().upvote("d2");
    await vi.advanceTimersByTimeAsync(400);
    const { doubts, snapshotNeeded } = r.get().state;
    expect(doubts.outgoing?.status).toBe("sent");
    expect(doubts.items.map((d) => d.text)).toContain("What is velocity?");
    expect(doubts.items.find((d) => d.id === "d2")?.votes).toBe(1);
    expect(snapshotNeeded).toBe(false);
    await vi.advanceTimersByTimeAsync(3_000);
    expect(r.get().state.snapshotNeeded).toBe(false);
  });

  it("ends with the learner's own report", async () => {
    const r = replay({ from: 330 });
    await vi.advanceTimersByTimeAsync(3_000);
    expect(r.get()).toMatchObject({ stage: "over", reportStatus: "ready", state: { report: { points: 100, rank: 3 } } });
  });

  it("stands at the door until Join is tapped", async () => {
    const r = replay({ door: "ready", from: 60 });
    expect(r.get().stage).toBe("ready");
    void r.get().join();
    expect(r.get().stage).toBe("joining");
    await vi.advanceTimersByTimeAsync(400);
    expect(r.get().stage).toBe("in");
    r.stop();
    expect(vi.getTimerCount()).toBe(0);
  });
});

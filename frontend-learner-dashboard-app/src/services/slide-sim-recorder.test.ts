import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("@/lib/auth/axiosInstance", () => ({ default: { post: vi.fn() } }));
vi.mock("@/constants/urls", () => ({ BASE_URL: "https://example.test" }));

import {
  cleanSimEvent,
  createSimRecorder,
  SimRefused,
  type SimBatch,
  type SimSaved,
} from "./slide-sim-recorder";

const KEY = "attempt-0001";
const ok = (b: SimBatch): SimSaved => ({ attemptId: "a1", received: b.events.length, stop: false });
const msg = (events: unknown[], extra: Record<string, unknown> = {}) => ({
  type: "vacademy:sim",
  attempt: KEY,
  part: "B00",
  events,
  ...extra,
});
const ev = (n: number, action = "inspected") => ({ n, t: n * 100, block: "look", action, target: "monitor" });

describe("cleanSimEvent", () => {
  it("needs a number and an action, and keeps only what the server takes", () => {
    expect(cleanSimEvent(null)).toBeNull();
    expect(cleanSimEvent({ n: 1 })).toBeNull();
    expect(cleanSimEvent({ n: 0, action: "x" })).toBeNull();
    expect(cleanSimEvent({ n: "3", action: "x" })).toBeNull();
    expect(cleanSimEvent({ n: 2.4, t: 12.6, action: " looked ", extra: 1, value: { a: 1 }, mark: "unsafe" })).toEqual({
      n: 2,
      t: 13,
      action: "looked",
      value: { a: 1 },
      mark: "unsafe",
    });
  });

  it("leaves out a value too big to keep and a time that is not a time", () => {
    const big = cleanSimEvent({ n: 1, t: -4, action: "x", value: { s: "y".repeat(3000) }, state: { ok: true } });
    expect(big).toEqual({ n: 1, action: "x", state: { ok: true } });
    const loop: Record<string, unknown> = {};
    loop.self = loop;
    expect(cleanSimEvent({ n: 1, action: "x", value: loop })).toEqual({ n: 1, action: "x" });
  });
});

describe("createSimRecorder", () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it("waits a moment, then sends the steps in one batch with the slide's place", async () => {
    const send = vi.fn(async (b: SimBatch) => ok(b));
    const r = createSimRecorder(() => ({ slideId: "s1", packageSessionId: "ps1", chapterId: "c1" }), send);
    r.push(msg([ev(1)]));
    r.push(msg([ev(2), ev(3)]));
    expect(send).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(2600);
    expect(send).toHaveBeenCalledTimes(1);
    const sent = send.mock.calls[0]![0];
    expect(sent).toMatchObject({ slideId: "s1", packageSessionId: "ps1", chapterId: "c1", attempt: KEY, part: "B00" });
    expect(sent.events.map((e) => e.n)).toEqual([1, 2, 3]);
    await vi.advanceTimersByTimeAsync(10_000);
    expect(send).toHaveBeenCalledTimes(1);
  });

  it("ignores other messages, bad keys and a number it already holds", async () => {
    const send = vi.fn(async (b: SimBatch) => ok(b));
    const r = createSimRecorder(() => ({ slideId: "s1" }), send);
    r.push({ type: "vacademy:progress", percent: 50 });
    r.push({ type: "vacademy:sim", attempt: "short", events: [ev(1)] });
    r.push("vacademy:sim");
    r.push(msg([ev(1), ev(1, "again"), { n: 2 }]));
    await vi.advanceTimersByTimeAsync(2600);
    expect(send).toHaveBeenCalledTimes(1);
    expect(send.mock.calls[0]![0].events).toEqual([ev(1)]);
  });

  it("sends the end at once, with the last steps", async () => {
    const send = vi.fn(async (b: SimBatch) => ok(b));
    const r = createSimRecorder(() => ({ slideId: "s1" }), send);
    r.push(msg([ev(1)], { end: { outcome: "handover", label: "Handed over" } }));
    await vi.advanceTimersByTimeAsync(1);
    expect(send).toHaveBeenCalledTimes(1);
    expect(send.mock.calls[0]![0].end).toEqual({ outcome: "handover", label: "Handed over" });
    // Answers given after the end still go, without the end again.
    r.push(msg([ev(2, "reflected")]));
    await vi.advanceTimersByTimeAsync(2600);
    expect(send).toHaveBeenCalledTimes(2);
    expect(send.mock.calls[1]![0].end).toBeUndefined();
  });

  it("splits a long run into batches and keeps the end for the last one", async () => {
    const send = vi.fn(async (b: SimBatch) => ok(b));
    const r = createSimRecorder(() => ({ slideId: "s1" }), send);
    r.push(msg(Array.from({ length: 120 }, (_, i) => ev(i + 1)), { end: { outcome: "done" } }));
    await vi.advanceTimersByTimeAsync(2000);
    expect(send.mock.calls.map((c) => c[0].events.length)).toEqual([50, 50, 20]);
    expect(send.mock.calls.map((c) => !!c[0].end)).toEqual([false, false, true]);
  });

  it("tries again after a failure and sends the same steps", async () => {
    let fail = true;
    const send = vi.fn(async (b: SimBatch) => {
      if (fail) throw new Error("network");
      return ok(b);
    });
    const r = createSimRecorder(() => ({ slideId: "s1" }), send);
    r.push(msg([ev(1), ev(2)]));
    await vi.advanceTimersByTimeAsync(2600);
    expect(send).toHaveBeenCalledTimes(1);
    fail = false;
    await vi.advanceTimersByTimeAsync(5100);
    expect(send).toHaveBeenCalledTimes(2);
    expect(send.mock.calls[1]![0].events.map((e) => e.n)).toEqual([1, 2]);
  });

  it("gives up quietly when the server refuses, says stop, or cannot be reached", async () => {
    const refused = vi.fn(async () => {
      throw new SimRefused("403");
    });
    const a = createSimRecorder(() => ({ slideId: "s1" }), refused);
    a.push(msg([ev(1)]));
    await vi.advanceTimersByTimeAsync(2600);
    a.push(msg([ev(2)]));
    await vi.advanceTimersByTimeAsync(60_000);
    expect(refused).toHaveBeenCalledTimes(1);

    const stop = vi.fn(async (): Promise<SimSaved> => ({ attemptId: null, received: 0, stop: true, reason: "ATTEMPT_LIMIT" }));
    const b = createSimRecorder(() => ({ slideId: "s1" }), stop);
    b.push(msg([ev(1)]));
    await vi.advanceTimersByTimeAsync(2600);
    b.push(msg([ev(2)]));
    await vi.advanceTimersByTimeAsync(60_000);
    expect(stop).toHaveBeenCalledTimes(1);

    const down = vi.fn(async () => {
      throw new Error("network");
    });
    const c = createSimRecorder(() => ({ slideId: "s1" }), down);
    c.push(msg([ev(1)]));
    await vi.advanceTimersByTimeAsync(10 * 60_000);
    expect(down).toHaveBeenCalledTimes(5);
    c.push(msg([ev(2)]));
    await vi.advanceTimersByTimeAsync(10 * 60_000);
    expect(down).toHaveBeenCalledTimes(5);
  });

  it("keeps the slide a step came from when the learner has moved on", async () => {
    const send = vi.fn(async (b: SimBatch) => ok(b));
    let place = { slideId: "s1", chapterId: "c1" };
    const r = createSimRecorder(() => place, send);
    r.push(msg([ev(1)]));
    place = { slideId: "s2", chapterId: "c2" };
    r.dispose();
    await vi.advanceTimersByTimeAsync(10);
    expect(send).toHaveBeenCalledTimes(1);
    expect(send.mock.calls[0]![0]).toMatchObject({ slideId: "s1", chapterId: "c1" });
    r.push(msg([ev(2)]));
    await vi.advanceTimersByTimeAsync(5000);
    expect(send).toHaveBeenCalledTimes(1);
  });

  it("sends nothing while the slide has no id", async () => {
    const send = vi.fn(async (b: SimBatch) => ok(b));
    const r = createSimRecorder(() => ({ slideId: "" }), send);
    r.push(msg([ev(1)]));
    await vi.advanceTimersByTimeAsync(5000);
    expect(send).not.toHaveBeenCalled();
  });
});

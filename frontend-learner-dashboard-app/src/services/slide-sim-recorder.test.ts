import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("@/lib/auth/axiosInstance", () => ({ default: { post: vi.fn() } }));
vi.mock("@/constants/urls", () => ({ BASE_URL: "https://example.test" }));

import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import {
  cleanSimEvent,
  createSimRecorder,
  postSimEvents,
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

describe("createSimRecorder, watched by the simulation player", () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  const watcher = () => ({
    onAccepted: vi.fn(),
    onRefused: vi.fn(),
    onEndSaved: vi.fn(),
    onSaved: vi.fn(),
    onTrouble: vi.fn(),
    onRecovered: vi.fn(),
  });

  it("sends a first batch at once when asked, and says when the attempt is taken and ended", async () => {
    const send = vi.fn(async (b: SimBatch) => ok(b));
    const watch = watcher();
    const r = createSimRecorder(() => ({ slideId: "s1" }), send, { watch });
    r.push(msg([ev(1)]), true);
    await vi.advanceTimersByTimeAsync(10);
    expect(send).toHaveBeenCalledTimes(1);
    expect(watch.onAccepted).toHaveBeenCalledTimes(1);
    expect(watch.onAccepted).toHaveBeenCalledWith(KEY);
    r.push(msg([ev(2)]));
    await vi.advanceTimersByTimeAsync(2600);
    expect(watch.onAccepted).toHaveBeenCalledTimes(1);
    expect(watch.onEndSaved).not.toHaveBeenCalled();
    // Each batch the server took is announced, so a closed player can bring its card up to date.
    expect(watch.onSaved).toHaveBeenCalledTimes(2);
    r.push(msg([ev(3)], { end: { outcome: "done", label: "Done" } }));
    await vi.advanceTimersByTimeAsync(10);
    expect(watch.onEndSaved).toHaveBeenCalledTimes(1);
    expect(watch.onEndSaved).toHaveBeenCalledWith(KEY);
    expect(watch.onSaved).toHaveBeenCalledTimes(3);
    expect(watch.onSaved).toHaveBeenLastCalledWith(KEY);
    expect(watch.onRefused).not.toHaveBeenCalled();
    expect(watch.onTrouble).not.toHaveBeenCalled();
  });

  it("passes on the server's reason when the attempt is not taken, and sends no more of it", async () => {
    const send = vi.fn(
      async (): Promise<SimSaved> => ({ attemptId: null, received: 0, stop: true, reason: "ATTEMPTS_USED" })
    );
    const watch = watcher();
    const r = createSimRecorder(() => ({ slideId: "s1" }), send, { watch });
    r.push(msg([ev(1)]), true);
    await vi.advanceTimersByTimeAsync(10);
    expect(watch.onRefused).toHaveBeenCalledWith(KEY, "ATTEMPTS_USED");
    expect(watch.onAccepted).not.toHaveBeenCalled();
    r.push(msg([ev(2)], { end: { outcome: "x" } }), true);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(send).toHaveBeenCalledTimes(1);
    expect(watch.onRefused).toHaveBeenCalledTimes(1);
    expect(watch.onEndSaved).not.toHaveBeenCalled();
    expect(watch.onSaved).not.toHaveBeenCalled();
  });

  it("tells a refusal before the attempt exists from a save that is lost after it", async () => {
    const never = vi.fn(async () => {
      throw new SimRefused("403");
    });
    const a = watcher();
    const first = createSimRecorder(() => ({ slideId: "s1" }), never, { watch: a });
    first.push(msg([ev(1)]), true);
    await vi.advanceTimersByTimeAsync(10);
    expect(a.onRefused).toHaveBeenCalledWith(KEY, "REFUSED");
    expect(a.onTrouble).not.toHaveBeenCalled();

    let refuse = false;
    const later = vi.fn(async (b: SimBatch) => {
      if (refuse) throw new SimRefused("403");
      return ok(b);
    });
    const b = watcher();
    const second = createSimRecorder(() => ({ slideId: "s1" }), later, { watch: b });
    second.push(msg([ev(1)]), true);
    await vi.advanceTimersByTimeAsync(10);
    refuse = true;
    second.push(msg([ev(2)]), true);
    await vi.advanceTimersByTimeAsync(10);
    expect(b.onRefused).not.toHaveBeenCalled();
    expect(b.onTrouble).toHaveBeenCalledWith(KEY, 1, true);
  });

  it("reports trouble, tries again, and says when a batch gets through", async () => {
    let fail = true;
    const send = vi.fn(async (b: SimBatch) => {
      if (fail) throw new Error("network");
      return ok(b);
    });
    const watch = watcher();
    const r = createSimRecorder(() => ({ slideId: "s1" }), send, { watch });
    r.push(msg([ev(1)]), true);
    await vi.advanceTimersByTimeAsync(10);
    expect(watch.onTrouble).toHaveBeenCalledWith(KEY, 1, false);
    expect(watch.onAccepted).not.toHaveBeenCalled();
    fail = false;
    r.flush();
    await vi.advanceTimersByTimeAsync(10);
    expect(send).toHaveBeenCalledTimes(2);
    expect(watch.onRecovered).toHaveBeenCalledTimes(1);
    expect(watch.onAccepted).toHaveBeenCalledWith(KEY);
    expect(send.mock.calls[1]![0].events.map((e) => e.n)).toEqual([1]);
  });

  it("never gives up while its owner says the attempt counts, and keeps every step", async () => {
    let fail = true;
    let counted = true;
    const send = vi.fn(async (b: SimBatch) => {
      if (fail) throw new Error("network");
      return ok(b);
    });
    const watch = watcher();
    const r = createSimRecorder(() => ({ slideId: "s1" }), send, { watch, keepTrying: () => counted });
    r.push(msg([ev(1), ev(2)]), true);
    await vi.advanceTimersByTimeAsync(20 * 60_000);
    expect(send.mock.calls.length).toBeGreaterThan(8);
    expect(watch.onTrouble.mock.calls.every((c) => c[2] === false)).toBe(true);
    r.push(msg([ev(3)], { end: { outcome: "done" } }));
    fail = false;
    await vi.advanceTimersByTimeAsync(91_000);
    const lastCall = send.mock.calls[send.mock.calls.length - 1]![0];
    expect(lastCall.events.map((e) => e.n)).toEqual([1, 2, 3]);
    expect(lastCall.end).toEqual({ outcome: "done", label: undefined });
    expect(watch.onEndSaved).toHaveBeenCalledWith(KEY);

    // Once the owner stops asking, the old rule is back: five failures in a row and it stops.
    fail = true;
    counted = false;
    const before = send.mock.calls.length;
    r.push(msg([ev(4)]), true);
    await vi.advanceTimersByTimeAsync(20 * 60_000);
    expect(send.mock.calls.length - before).toBe(5);
    expect(watch.onTrouble.mock.calls[watch.onTrouble.mock.calls.length - 1]).toEqual([KEY, 5, true]);
  });

  it("once disposed tries five more times and then gives up, even for a counted attempt", async () => {
    const send = vi.fn(async () => {
      throw new Error("network");
    });
    const r = createSimRecorder(() => ({ slideId: "s1" }), send, { keepTrying: () => true });
    r.push(msg([ev(1)]), true);
    await vi.advanceTimersByTimeAsync(10);
    expect(send).toHaveBeenCalledTimes(1);
    r.dispose();
    await vi.advanceTimersByTimeAsync(30 * 60_000);
    expect(send).toHaveBeenCalledTimes(6);
  });

  it("starts its tries afresh on the way out after a long outage, so a finished attempt's end is not lost to one more failure", async () => {
    let fail = true;
    const send = vi.fn(async (b: SimBatch) => {
      if (fail) throw new Error("network");
      return ok(b);
    });
    const watch = watcher();
    const r = createSimRecorder(() => ({ slideId: "s1" }), send, { watch, keepTrying: () => true });
    r.push(msg([ev(1)]), true);
    // Long enough for far more than five failures in a row.
    await vi.advanceTimersByTimeAsync(10 * 60_000);
    expect(send.mock.calls.length).toBeGreaterThan(6);
    r.push(msg([ev(2)], { end: { outcome: "done" } }));
    await vi.advanceTimersByTimeAsync(10);
    const before = send.mock.calls.length;
    // The learner leaves while the server still cannot be reached.
    r.dispose();
    await vi.advanceTimersByTimeAsync(6_000);
    expect(send.mock.calls.length - before).toBe(2);
    expect(watch.onTrouble.mock.calls.every((c) => c[2] === false)).toBe(true);
    // The connection returns before the tries run out.
    fail = false;
    await vi.advanceTimersByTimeAsync(16_000);
    expect(watch.onEndSaved).toHaveBeenCalledWith(KEY);
    const lastCall = send.mock.calls[send.mock.calls.length - 1]![0];
    expect(lastCall.events.map((e) => e.n)).toEqual([1, 2]);
    expect(lastCall.end).toEqual({ outcome: "done", label: undefined });
  });

  it("while the server cannot be reached a long attempt waits its turn, instead of sending on every step", async () => {
    let fail = false;
    const send = vi.fn(async (b: SimBatch) => {
      if (fail) throw new Error("network");
      return ok(b);
    });
    const r = createSimRecorder(() => ({ slideId: "s1" }), send, { keepTrying: () => true });
    r.push(msg([ev(1)]), true);
    await vi.advanceTimersByTimeAsync(10);
    expect(send).toHaveBeenCalledTimes(1);
    fail = true;
    // Forty-five more steps: enough to send at once, and it fails.
    r.push(msg(Array.from({ length: 45 }, (_, i) => ev(i + 2))));
    await vi.advanceTimersByTimeAsync(10);
    expect(send).toHaveBeenCalledTimes(2);
    // Each further step used to send again at once. Now the next try keeps its place (5 s).
    for (let n = 47; n < 57; n += 1) {
      r.push(msg([ev(n)]));
      await vi.advanceTimersByTimeAsync(100);
    }
    expect(send).toHaveBeenCalledTimes(2);
    await vi.advanceTimersByTimeAsync(5_000);
    expect(send).toHaveBeenCalledTimes(3);
    // An end still goes at once.
    r.push(msg([ev(57)], { end: { outcome: "done" } }));
    await vi.advanceTimersByTimeAsync(10);
    expect(send).toHaveBeenCalledTimes(4);
  });

  it("still sends the end of an attempt that holds all the steps it may", async () => {
    const send = vi.fn(
      async (b: SimBatch): Promise<SimSaved> =>
        send.mock.calls.length === 1
          ? { attemptId: "a1", received: b.events.length, stop: true, reason: "EVENT_LIMIT" }
          : ok(b)
    );
    const watch = watcher();
    const r = createSimRecorder(() => ({ slideId: "s1" }), send, { watch });
    r.push(msg([ev(1)]), true);
    await vi.advanceTimersByTimeAsync(10);
    expect(watch.onAccepted).toHaveBeenCalledWith(KEY);
    expect(watch.onRefused).not.toHaveBeenCalled();
    r.push(msg([ev(2), ev(3)]));
    await vi.advanceTimersByTimeAsync(10_000);
    expect(send).toHaveBeenCalledTimes(1);
    r.push(msg([ev(4)], { end: { outcome: "done", label: "Done" } }));
    await vi.advanceTimersByTimeAsync(10);
    expect(send).toHaveBeenCalledTimes(2);
    expect(send.mock.calls[1]![0].events).toEqual([]);
    expect(send.mock.calls[1]![0].end).toEqual({ outcome: "done", label: "Done" });
    expect(watch.onEndSaved).toHaveBeenCalledWith(KEY);
  });

  it("abandoned: an attempt the server does not hold is dropped, and a save already on its way is still told", async () => {
    let release: (v: SimSaved) => void = () => undefined;
    const send = vi.fn(
      () =>
        new Promise<SimSaved>((resolve) => {
          release = resolve;
        })
    );
    const watch = watcher();
    const r = createSimRecorder(() => ({ slideId: "s1" }), send, { watch });
    r.push(msg([ev(1)]), true);
    await vi.advanceTimersByTimeAsync(10);
    expect(send).toHaveBeenCalledTimes(1);
    r.push(msg([ev(2)]));
    r.abandon();
    // The first batch was already on the wire and the server took it: the owner must hear,
    // so the card can show that the attempt was used.
    release({ attemptId: "a1", received: 1, stop: false });
    await vi.advanceTimersByTimeAsync(60_000);
    expect(watch.onAccepted).toHaveBeenCalledWith(KEY);
    expect(watch.onSaved).toHaveBeenCalledWith(KEY);
    // Nothing more of it is sent, and nothing new is taken in.
    expect(send).toHaveBeenCalledTimes(1);
    expect(r.push(msg([ev(3)]), true)).toBe(false);
    r.flush();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(send).toHaveBeenCalledTimes(1);
  });

  it("abandoned: an attempt that never left is not sent at all", async () => {
    const send = vi.fn(async () => {
      throw new Error("network");
    });
    const watch = watcher();
    const r = createSimRecorder(() => ({ slideId: "s1" }), send, { watch, keepTrying: () => true });
    r.push(msg([ev(1)]), true);
    await vi.advanceTimersByTimeAsync(10);
    expect(send).toHaveBeenCalledTimes(1);
    r.abandon();
    await vi.advanceTimersByTimeAsync(30 * 60_000);
    expect(send).toHaveBeenCalledTimes(1);
    expect(watch.onAccepted).not.toHaveBeenCalled();
  });

  it("abandoned: what belongs to an attempt the server holds is still sent, the attempt waiting at the door is not", async () => {
    const OTHER = "attempt-0002";
    let fail = false;
    const send = vi.fn(async (b: SimBatch) => {
      if (fail) throw new Error("network");
      return ok(b);
    });
    const watch = watcher();
    const r = createSimRecorder(() => ({ slideId: "s1" }), send, { watch, keepTrying: () => true });
    r.push(msg([ev(1)]), true);
    await vi.advanceTimersByTimeAsync(10);
    expect(watch.onAccepted).toHaveBeenCalledWith(KEY);
    // The connection drops. The first attempt's last step and its end wait; the page moves on
    // to a second attempt, which waits behind them.
    fail = true;
    r.push(msg([ev(2)], { end: { outcome: "handover" } }));
    r.push({ type: "vacademy:sim", attempt: OTHER, part: "C01", events: [ev(1)] }, true);
    await vi.advanceTimersByTimeAsync(10);
    expect(watch.onTrouble).toHaveBeenCalledWith(KEY, 1, false);
    // The learner leaves the shut door, and the connection returns.
    r.abandon();
    fail = false;
    await vi.advanceTimersByTimeAsync(10_000);
    expect(watch.onEndSaved).toHaveBeenCalledWith(KEY);
    const sent = send.mock.calls.map((c) => c[0]);
    expect(sent.some((b) => b.attempt === KEY && b.end?.outcome === "handover")).toBe(true);
    // The second attempt was tried only once, before the learner left, and never again.
    expect(sent.filter((b) => b.attempt === OTHER).length).toBe(0);
    expect(watch.onAccepted).toHaveBeenCalledTimes(1);
  });

  it("abandoned: an attempt played to the end before the door is still sent", async () => {
    let fail = true;
    const send = vi.fn(async (b: SimBatch) => {
      if (fail) throw new Error("network");
      return ok(b);
    });
    const watch = watcher();
    const r = createSimRecorder(() => ({ slideId: "s1" }), send, { watch, keepTrying: () => true });
    // A page that reports once, at the end.
    r.push(msg([ev(1), ev(2)], { end: { outcome: "done" } }), true);
    await vi.advanceTimersByTimeAsync(10);
    r.abandon();
    fail = false;
    await vi.advanceTimersByTimeAsync(10_000);
    expect(watch.onAccepted).toHaveBeenCalledWith(KEY);
    expect(watch.onEndSaved).toHaveBeenCalledWith(KEY);
  });

  it("keeps recording when its owner's code throws", async () => {
    const send = vi.fn(async (b: SimBatch) => ok(b));
    const r = createSimRecorder(() => ({ slideId: "s1" }), send, {
      watch: {
        onAccepted: () => {
          throw new Error("owner");
        },
      },
    });
    r.push(msg([ev(1)]), true);
    await vi.advanceTimersByTimeAsync(10);
    r.push(msg([ev(2)]), true);
    await vi.advanceTimersByTimeAsync(300);
    expect(send).toHaveBeenCalledTimes(2);
  });
});

describe("postSimEvents", () => {
  it("gives the server twenty seconds, so a dead connection fails and the batch is tried again", async () => {
    const post = vi.mocked(authenticatedAxiosInstance.post);
    post.mockResolvedValueOnce({ data: { attemptId: "a1", received: 1, stop: false } });
    const batch: SimBatch = { slideId: "s1", attempt: KEY, events: [{ n: 1, action: "inspected" }] };
    await expect(postSimEvents(batch)).resolves.toEqual({ attemptId: "a1", received: 1, stop: false });
    expect(post).toHaveBeenCalledWith(expect.stringContaining("/sim/events"), batch, { timeout: 20000 });
    // A time-out has no answer from the server: it is not a refusal, so the recorder tries again.
    post.mockRejectedValueOnce(Object.assign(new Error("timeout of 20000ms exceeded"), { code: "ECONNABORTED" }));
    await expect(postSimEvents(batch)).rejects.not.toBeInstanceOf(SimRefused);
    post.mockRejectedValueOnce({ response: { status: 403 } });
    await expect(postSimEvents(batch)).rejects.toBeInstanceOf(SimRefused);
  });
});

describe("createSimRecorder, many attempts in one sitting", () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  const key = (i: number) => `attempt-${String(i).padStart(4, "0")}`;

  it("says whether it took a message in", async () => {
    const send = vi.fn(async (): Promise<SimSaved> => ({ attemptId: null, received: 0, stop: true, reason: "ATTEMPT_LIMIT" }));
    const r = createSimRecorder(() => ({ slideId: "s1" }), send);
    expect(r.push({ type: "other" })).toBe(false);
    expect(r.push({ type: "vacademy:sim", attempt: "short", events: [ev(1)] })).toBe(false);
    expect(r.push(msg([ev(1)]), true)).toBe(true);
    await vi.advanceTimersByTimeAsync(10);
    // The server would not take the attempt: nothing more of it is taken in.
    expect(r.push(msg([ev(2)]))).toBe(false);
    r.dispose();
    expect(r.push({ type: "vacademy:sim", attempt: key(2), events: [ev(1)] })).toBe(false);
  });

  it("makes room for a new attempt by forgetting one that has nothing left to send", async () => {
    const send = vi.fn(async (b: SimBatch) => ok(b));
    const r = createSimRecorder(() => ({ slideId: "s1" }), send);
    for (let i = 1; i <= 25; i++) {
      expect(r.push({ type: "vacademy:sim", attempt: key(i), events: [ev(1)] }, true)).toBe(true);
      await vi.advanceTimersByTimeAsync(300);
    }
    expect(send).toHaveBeenCalledTimes(25);
    expect(send.mock.calls[24]![0].attempt).toBe(key(25));
  });

  it("takes no new attempt while twenty are still waiting to be sent", async () => {
    const send = vi.fn(async () => {
      throw new Error("network");
    });
    const r = createSimRecorder(() => ({ slideId: "s1" }), send, { keepTrying: () => true });
    for (let i = 1; i <= 20; i++) expect(r.push({ type: "vacademy:sim", attempt: key(i), events: [ev(1)] })).toBe(true);
    expect(r.push({ type: "vacademy:sim", attempt: key(21), events: [ev(1)] })).toBe(false);
  });
});

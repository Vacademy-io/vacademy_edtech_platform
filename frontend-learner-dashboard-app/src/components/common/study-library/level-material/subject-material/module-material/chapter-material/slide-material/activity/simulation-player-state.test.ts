import { describe, expect, it } from "vitest";
import {
  attemptKeyOf,
  isComplete,
  isCounted,
  knowsAttempt,
  leavesAShutDoor,
  leavingCostsAnAttempt,
  leavingMayLoseAResult,
  PLAYER_START,
  playerStep,
  readSimStatus,
  simulationConfig,
  type PlayerEvent,
  type PlayerState,
} from "./simulation-player-state";

const FILE = "9184e617-e70a-4393-a859-b729b3e092ed";
const K1 = "attempt-0001";
const K2 = "attempt-0002";

const status = (over: Record<string, unknown> = {}) =>
  readSimStatus({
    slideId: "s1",
    mode: "ASSESSMENT",
    maxAttempts: 2,
    preview: false,
    canStart: true,
    packageFileId: FILE,
    packageVersion: "0.2.0",
    parts: [
      { id: "B00", label: "1. The handover", used: 1, left: 1, finished: true },
      { id: "C01", label: "2. The pressure looks fine", used: 0, left: 2, finished: false },
    ],
    left: null,
    finishedParts: 1,
    totalParts: 2,
    attempts: [
      {
        attemptId: "a1",
        part: "B00",
        partLabel: "1. The handover",
        mode: "ASSESSMENT",
        status: "FINISHED",
        outcomeLabel: "A quiet start.",
        steps: 6,
        activeMs: 22000,
        startedAt: "2026-12-24T10:00:00Z",
        finishedAt: "2026-12-24T10:01:00Z",
        counted: true,
      },
    ],
    ...over,
  })!;

/** Runs events in order and returns the last state with every effect asked for. */
function run(events: PlayerEvent[], counted: boolean, from: PlayerState = PLAYER_START) {
  let state = from;
  const effects: string[] = [];
  for (const event of events) {
    const out = playerStep(state, event, counted);
    state = out.state;
    effects.push(...out.effects);
  }
  return { state, effects };
}

describe("readSimStatus", () => {
  it("reads the server's answer", () => {
    const s = status();
    expect(s).toMatchObject({
      mode: "ASSESSMENT",
      maxAttempts: 2,
      preview: false,
      canStart: true,
      packageFileId: FILE,
      packageVersion: "0.2.0",
      left: null,
      finishedParts: 1,
      totalParts: 2,
    });
    expect(s.parts).toEqual([
      { id: "B00", label: "1. The handover", used: 1, left: 1, finished: true },
      { id: "C01", label: "2. The pressure looks fine", used: 0, left: 2, finished: false },
    ]);
    expect(s.attempts[0]).toMatchObject({ attemptId: "a1", part: "B00", finished: true, steps: 6, counted: true });
  });

  it("copes with an answer that is not the shape it expects", () => {
    expect(readSimStatus(null)).toBeNull();
    expect(readSimStatus("ok")).toBeNull();
    expect(readSimStatus([])).toBeNull();
    const bare = readSimStatus({})!;
    expect(bare).toEqual({
      mode: "PRACTICE",
      maxAttempts: 0,
      preview: false,
      canStart: true,
      packageFileId: null,
      packageVersion: "",
      parts: [],
      left: null,
      finishedParts: 0,
      totalParts: 1,
      attempts: [],
    });
    const odd = readSimStatus({
      packageFileId: "https://evil.test/x.html",
      parts: [{ label: "no id" }, { id: "P1", left: "2", used: -1 }, "x"],
      attempts: [{ part: "P1" }, { attemptId: "a2", counted: false, status: "STARTED" }],
      finishedParts: 9,
      totalParts: 0,
      left: -4,
    })!;
    expect(odd.packageFileId).toBeNull();
    expect(odd.parts).toEqual([{ id: "P1", label: "P1", used: 0, left: null, finished: false }]);
    expect(odd.attempts).toHaveLength(1);
    expect(odd.attempts[0]).toMatchObject({ attemptId: "a2", counted: false, finished: false });
    expect(odd.totalParts).toBe(1);
    expect(odd.finishedParts).toBe(1);
    expect(odd.left).toBe(0);
  });

  it("knows which attempts count and when the slide is complete", () => {
    expect(isCounted(status())).toBe(true);
    expect(isCounted(status({ preview: true }))).toBe(false);
    expect(isCounted(status({ mode: "PRACTICE" }))).toBe(false);
    expect(isCounted(null)).toBe(false);
    expect(isComplete(status())).toBe(false);
    expect(isComplete(status({ finishedParts: 2 }))).toBe(true);
    expect(isComplete(status({ finishedParts: 2, preview: true }))).toBe(false);
  });
});

describe("simulationConfig", () => {
  it("tells the page the mode and the attempts left for each part", () => {
    expect(simulationConfig(status())).toEqual({
      type: "vacademy:sim:config",
      format: 1,
      preview: false,
      mode: "ASSESSMENT",
      parts: { B00: { left: 1 }, C01: { left: 2 } },
      left: null,
    });
  });

  it("uses the top-level number when the simulation lists no parts", () => {
    expect(simulationConfig(status({ parts: [], left: 1, totalParts: 1 }))).toMatchObject({ parts: null, left: 1 });
  });

  it("never passes a limit on in a preview", () => {
    expect(simulationConfig(status({ preview: true }))).toMatchObject({
      preview: true,
      parts: { B00: { left: null }, C01: { left: null } },
      left: null,
    });
  });
});

describe("attemptKeyOf", () => {
  it("reads the key of a simulation message only", () => {
    expect(attemptKeyOf({ type: "vacademy:sim", attempt: K1 })).toBe(K1);
    expect(attemptKeyOf({ type: "vacademy:sim", attempt: "short" })).toBeNull();
    expect(attemptKeyOf({ type: "vacademy:progress", attempt: K1 })).toBeNull();
    expect(attemptKeyOf(null)).toBeNull();
    expect(attemptKeyOf("vacademy:sim")).toBeNull();
  });
});

describe("playerStep, a counted assessment", () => {
  it("holds a new attempt at the door until the server takes it", () => {
    const first = run([{ type: "message", attempt: K1, end: false }], true);
    expect(first.state.door).toBe("starting");
    expect(first.state.pending).toEqual([K1]);
    expect(first.effects).toEqual(["SEND"]);

    const more = run([{ type: "message", attempt: K1, end: false }], true, first.state);
    expect(more.effects).toEqual([]);
    expect(more.state.pending).toEqual([K1]);

    const taken = run([{ type: "accepted", attempt: K1 }], true, first.state);
    expect(taken.state.door).toBe("open");
    expect(taken.state.pending).toEqual([]);
    expect(taken.state.accepted).toEqual([K1]);
    expect(taken.effects).toEqual(["REFRESH_STATUS"]);
  });

  it("closes and says why when the server refuses the attempt", () => {
    for (const reason of ["ATTEMPTS_USED", "UNKNOWN_PART"] as const) {
      const out = run(
        [
          { type: "message", attempt: K1, end: false },
          { type: "refused", attempt: K1, reason },
        ],
        true
      );
      expect(out.state.closed).toBe(reason);
      expect(out.state.pending).toEqual([]);
    }
    const other = run(
      [
        { type: "message", attempt: K1, end: false },
        { type: "refused", attempt: K1, reason: "DAILY_LIMIT" },
      ],
      true
    );
    expect(other.state.closed).toBe("NOT_STARTED");
  });

  it("offers to try again when the server cannot be reached, and opens by itself when a retry gets through", () => {
    const stuck = run(
      [
        { type: "message", attempt: K1, end: false },
        { type: "trouble", attempt: K1, failures: 1, gaveUp: false },
      ],
      true
    );
    expect(stuck.state.door).toBe("unreachable");
    expect(stuck.state.notice).toBeNull();
    expect(stuck.state.closed).toBeNull();

    const again = run([{ type: "retry" }], true, stuck.state);
    expect(again.state.door).toBe("starting");
    expect(again.effects).toEqual(["SEND"]);

    const through = run([{ type: "recovered" }, { type: "accepted", attempt: K1 }], true, stuck.state);
    expect(through.state.door).toBe("open");
  });

  it("gives up the door when the recorder has given up", () => {
    const out = run(
      [
        { type: "message", attempt: K1, end: false },
        { type: "trouble", attempt: K1, failures: 5, gaveUp: true },
      ],
      true
    );
    expect(out.state.closed).toBe("NOT_STARTED");
  });

  it("tells the learner when saving keeps failing during an attempt, and stops telling when it works again", () => {
    const open = run(
      [
        { type: "message", attempt: K1, end: false },
        { type: "accepted", attempt: K1 },
      ],
      true
    ).state;
    const once = run([{ type: "trouble", attempt: K1, failures: 1, gaveUp: false }], true, open);
    expect(once.state.notice).toBeNull();
    expect(once.state.door).toBe("open");
    const twice = run([{ type: "trouble", attempt: K1, failures: 2, gaveUp: false }], true, once.state);
    expect(twice.state.notice).toBe("SAVING_FAILS");
    expect(run([{ type: "recovered" }], true, twice.state).state.notice).toBeNull();
  });

  it("asks for the numbers again when an end is saved, and remembers progress may have moved", () => {
    const out = run(
      [
        { type: "message", attempt: K1, end: false },
        { type: "accepted", attempt: K1 },
        { type: "message", attempt: K1, end: true },
        { type: "endSaved", attempt: K1 },
      ],
      true
    );
    expect(out.effects).toEqual(["SEND", "REFRESH_STATUS", "REFRESH_STATUS"]);
    expect(out.state.progressMoved).toBe(true);
    expect(out.state.ended).toEqual([K1]);
  });

  it("holds each new attempt in turn", () => {
    const out = run(
      [
        { type: "message", attempt: K1, end: false },
        { type: "accepted", attempt: K1 },
        { type: "message", attempt: K1, end: true },
        { type: "message", attempt: K2, end: false },
      ],
      true
    );
    expect(out.state.door).toBe("starting");
    expect(out.state.pending).toEqual([K2]);
  });

  it("does nothing once closed", () => {
    const closed = run([{ type: "exit" }], true).state;
    expect(closed.closed).toBe("EXIT");
    const after = run(
      [
        { type: "message", attempt: K1, end: false },
        { type: "refused", attempt: K1, reason: "ATTEMPTS_USED" },
      ],
      true,
      closed
    );
    expect(after.state).toBe(closed);
    expect(after.effects).toEqual([]);
  });
});

describe("playerStep, practice and preview", () => {
  it("holds nothing at the door", () => {
    const out = run(
      [
        { type: "message", attempt: K1, end: false },
        { type: "accepted", attempt: K1 },
      ],
      false
    );
    expect(out.state.door).toBe("open");
    expect(out.state.pending).toEqual([]);
    expect(out.effects).toEqual([]);
  });

  it("still obeys the server when it turns out a limit applies after all", () => {
    const out = run(
      [
        { type: "message", attempt: K1, end: false },
        { type: "refused", attempt: K1, reason: "ATTEMPTS_USED" },
      ],
      false
    );
    expect(out.state.closed).toBe("ATTEMPTS_USED");
  });

  it("lets the learner play on when recording is refused or cannot be reached, and says so", () => {
    const refused = run(
      [
        { type: "message", attempt: K1, end: false },
        { type: "refused", attempt: K1, reason: "ATTEMPT_LIMIT" },
      ],
      false
    );
    expect(refused.state.closed).toBeNull();
    expect(refused.state.notice).toBe("NOT_RECORDED");
    expect(knowsAttempt(refused.state, K1)).toBe(true);

    const blip = run([{ type: "trouble", attempt: K1, failures: 3, gaveUp: false }], false);
    expect(blip.state.notice).toBeNull();
    const lost = run([{ type: "trouble", attempt: K1, failures: 5, gaveUp: true }], false);
    expect(lost.state.notice).toBe("SAVING_FAILS");
    expect(lost.state.closed).toBeNull();
  });

  it("refreshes the numbers after an end is saved", () => {
    const out = run(
      [
        { type: "message", attempt: K1, end: true },
        { type: "accepted", attempt: K1 },
        { type: "endSaved", attempt: K1 },
      ],
      false
    );
    expect(out.effects).toEqual(["REFRESH_STATUS"]);
    expect(out.state.progressMoved).toBe(true);
  });
});

describe("leaving", () => {
  const open = run(
    [
      { type: "message", attempt: K1, end: false },
      { type: "accepted", attempt: K1 },
    ],
    true
  ).state;

  it("asks first only while a counted attempt is open", () => {
    expect(leavingCostsAnAttempt(PLAYER_START, true)).toBe(false);
    expect(leavingCostsAnAttempt(open, true)).toBe(true);
    expect(leavingCostsAnAttempt(open, false)).toBe(false);
    const ended = run([{ type: "message", attempt: K1, end: true }], true, open).state;
    expect(leavingCostsAnAttempt(ended, true)).toBe(false);
    const starting = run([{ type: "message", attempt: K2, end: false }], true, ended).state;
    expect(leavingCostsAnAttempt(starting, true)).toBe(true);
  });

  it("does not ask at a door that could not be passed, and that attempt must not start after the learner has gone", () => {
    const stuck = run(
      [
        { type: "message", attempt: K1, end: false },
        { type: "trouble", attempt: K1, failures: 1, gaveUp: false },
      ],
      true
    ).state;
    expect(leavingCostsAnAttempt(stuck, true)).toBe(false);
    expect(leavesAShutDoor(stuck)).toBe(true);
    expect(leavesAShutDoor(open)).toBe(false);
    expect(leavesAShutDoor(PLAYER_START)).toBe(false);
  });

  it("at a door still waiting for its answer the attempt is sent, not dropped: the learner was told it counts", () => {
    const starting = run([{ type: "message", attempt: K1, end: false }], true).state;
    expect(starting.door).toBe("starting");
    expect(leavingCostsAnAttempt(starting, true)).toBe(true);
    expect(leavesAShutDoor(starting)).toBe(false);
    // A page that reports once, at the end, and closes itself straight away.
    const atOnce = run([{ type: "message", attempt: K1, end: true }], true).state;
    expect(leavesAShutDoor(atOnce)).toBe(false);
  });

  it("judges only the attempt the page is on, not one the learner left earlier through the page's own menu", () => {
    // K1 was started and left without an end (the page's "restart"); K2 was then played to the end.
    const second = run(
      [
        { type: "message", attempt: K2, end: false },
        { type: "accepted", attempt: K2 },
      ],
      true,
      open
    ).state;
    expect(second.current).toBe(K2);
    expect(leavingCostsAnAttempt(second, true)).toBe(true);
    const done = run([{ type: "message", attempt: K2, end: true }], true, second).state;
    expect(leavingCostsAnAttempt(done, true)).toBe(false);
    // A late step of the attempt left earlier does not make it the current one again.
    const late = run([{ type: "message", attempt: K1, end: false }], true, done).state;
    expect(late.current).toBe(K2);
    expect(leavingCostsAnAttempt(late, true)).toBe(false);
  });

  it("warns before leaving while a finished attempt's end has not reached the server", () => {
    const ended = run([{ type: "message", attempt: K1, end: true }], true, open).state;
    // Reported and on its way: nothing is wrong yet, so nothing is asked.
    expect(leavingMayLoseAResult(ended, true)).toBe(false);
    const failing = run([{ type: "trouble", attempt: K1, failures: 1, gaveUp: false }], true, ended).state;
    expect(failing.failing).toBe(true);
    expect(leavingCostsAnAttempt(failing, true)).toBe(false);
    expect(leavingMayLoseAResult(failing, true)).toBe(true);
    expect(leavingMayLoseAResult(failing, false)).toBe(false);
    // It went through: nothing to lose any more.
    const saved = run([{ type: "recovered" }, { type: "endSaved", attempt: K1 }], true, failing).state;
    expect(saved.failing).toBe(false);
    expect(saved.endSaved).toEqual([K1]);
    expect(leavingMayLoseAResult(saved, true)).toBe(false);
    // Trouble with nothing finished is the ordinary question, not this one.
    const midway = run([{ type: "trouble", attempt: K1, failures: 3, gaveUp: false }], true, open).state;
    expect(leavingMayLoseAResult(midway, true)).toBe(false);
    expect(leavingCostsAnAttempt(midway, true)).toBe(true);
  });
});

describe("the door when an earlier attempt's steps are stuck", () => {
  // K1 is held by the server; its last steps and its end are still queued when the connection drops.
  const first = run(
    [
      { type: "message", attempt: K1, end: false },
      { type: "accepted", attempt: K1 },
      { type: "message", attempt: K1, end: true },
    ],
    true
  ).state;

  it("lets the learner ask again instead of leaving them behind the cover", () => {
    const next = run([{ type: "message", attempt: K2, end: false }], true, first);
    expect(next.state.door).toBe("starting");
    // The recorder sends in order: the batch that fails is K1's, not the one at the door.
    const stuck = run([{ type: "trouble", attempt: K1, failures: 1, gaveUp: false }], true, next.state).state;
    expect(stuck.door).toBe("unreachable");
    expect(stuck.closed).toBeNull();
    expect(stuck.pending).toEqual([K2]);
    // Leaving now: the attempt at the door has not started, but K1's result is not saved.
    expect(leavingCostsAnAttempt(stuck, true)).toBe(false);
    expect(leavingMayLoseAResult(stuck, true)).toBe(true);
    expect(leavesAShutDoor(stuck)).toBe(true);
    const again = run([{ type: "retry" }], true, stuck);
    expect(again.state.door).toBe("starting");
    expect(again.effects).toEqual(["SEND"]);
    const through = run(
      [{ type: "recovered" }, { type: "endSaved", attempt: K1 }, { type: "accepted", attempt: K2 }],
      true,
      again.state
    ).state;
    expect(through.door).toBe("open");
    expect(through.failing).toBe(false);
    expect(leavingMayLoseAResult(through, true)).toBe(false);
  });

  it("does not close the door for good when only the earlier attempt was given up", () => {
    const next = run([{ type: "message", attempt: K2, end: false }], true, first).state;
    // The server refused K1's batch for good (access lost): K2 is tried next and decides for itself.
    const out = run([{ type: "trouble", attempt: K1, failures: 1, gaveUp: true }], true, next).state;
    expect(out.closed).toBeNull();
    expect(out.door).toBe("starting");
    expect(out.notice).toBe("SAVING_FAILS");
  });
});

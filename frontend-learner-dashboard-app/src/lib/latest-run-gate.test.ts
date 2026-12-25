import { describe, expect, it } from "vitest";
import { createLatestRunGate } from "./latest-run-gate";

/** A run that resolves when the test says so, like a request that takes its own time. */
function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((r) => (resolve = r));
  return { promise, resolve };
}

describe("createLatestRunGate", () => {
  it("lets a single run apply", () => {
    const gate = createLatestRunGate();
    expect(gate.claim(gate.start())).toBe(true);
  });

  it("lets runs that finish in the order they started each apply", () => {
    const gate = createLatestRunGate();
    const first = gate.start();
    const second = gate.start();
    expect(gate.claim(first)).toBe(true);
    expect(gate.claim(second)).toBe(true);
  });

  it("drops an older run that finishes after a newer one", () => {
    const gate = createLatestRunGate();
    const first = gate.start();
    const second = gate.start();
    expect(gate.claim(second)).toBe(true);
    expect(gate.claim(first)).toBe(false);
  });

  it("still takes an older run when the newer one never applied", () => {
    const gate = createLatestRunGate();
    const first = gate.start();
    gate.start(); // fails: never claims
    expect(gate.claim(first)).toBe(true);
  });

  it("does not let one run apply twice", () => {
    const gate = createLatestRunGate();
    const run = gate.start();
    expect(gate.claim(run)).toBe(true);
    expect(gate.claim(run)).toBe(false);
  });

  it("keeps two gates apart", () => {
    const a = createLatestRunGate();
    const b = createLatestRunGate();
    const later = (a.start(), a.start());
    expect(a.claim(later)).toBe(true);
    expect(b.claim(b.start())).toBe(true);
  });

  // The home page's points: the effect ran once before attendance had loaded
  // (live classes worth 0) and once after (worth 60). Whichever finished last
  // was shown, so the figure changed from one visit to the next.
  it("shows the figure from the complete inputs whichever request is slower", async () => {
    for (const slowRun of ["early", "late"] as const) {
      const gate = createLatestRunGate();
      let shown: number | null = null;
      const early = deferred<number>();
      const late = deferred<number>();
      const run = async (work: Promise<number>) => {
        const ticket = gate.start();
        const figure = await work;
        if (gate.claim(ticket)) shown = figure;
      };
      const runs = [run(early.promise), run(late.promise)];
      if (slowRun === "early") {
        late.resolve(60);
        await runs[1];
        early.resolve(0);
      } else {
        early.resolve(0);
        await runs[0];
        late.resolve(60);
      }
      await Promise.all(runs);
      expect(shown).toBe(60);
    }
  });
});

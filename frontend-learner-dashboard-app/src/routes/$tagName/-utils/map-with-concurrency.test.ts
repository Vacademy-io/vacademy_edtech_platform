import { describe, expect, it } from "vitest";
import { mapWithConcurrency } from "./map-with-concurrency";

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));

describe("mapWithConcurrency", () => {
  it("keeps the items' order whatever order the calls finish in", async () => {
    const out = await mapWithConcurrency([30, 5, 15, 1], 3, async (ms, i) => {
      await wait(ms);
      return `${i}:${ms}`;
    });
    expect(out).toEqual(["0:30", "1:5", "2:15", "3:1"]);
  });

  it("never has more than `limit` calls in flight", async () => {
    let active = 0;
    let peak = 0;
    await mapWithConcurrency(Array.from({ length: 20 }, (_, i) => i), 6, async () => {
      active++;
      peak = Math.max(peak, active);
      await wait(2);
      active--;
    });
    expect(peak).toBe(6);
  });

  it("handles an empty list and a limit larger than the list", async () => {
    expect(await mapWithConcurrency([], 6, async (x: number) => x)).toEqual([]);
    expect(await mapWithConcurrency([1, 2], 10, async (x) => x * 2)).toEqual([2, 4]);
  });
});

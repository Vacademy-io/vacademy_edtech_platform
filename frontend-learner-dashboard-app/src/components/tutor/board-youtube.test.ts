import { afterEach, describe, expect, it, vi } from "vitest";
import { WIDE, fetchVideoRatio, fitInside, formatClock, ratioOf } from "./board-youtube";

afterEach(() => vi.unstubAllGlobals());

describe("board YouTube sizes", () => {
  it("fits a wide, a 4:3 and a portrait video inside the stage without cutting", () => {
    const stage = { width: 1600, height: 900 };
    expect(fitInside(stage, WIDE)).toEqual({ width: 1600, height: 900 });
    expect(fitInside(stage, 4 / 3)).toEqual({ width: 1200, height: 900 });
    expect(fitInside(stage, 9 / 16)).toEqual({ width: 506.25, height: 900 });
    expect(fitInside({ width: 390, height: 700 }, WIDE).width).toBe(390);
  });

  it("reads YouTube's rounded 200x113 as 16:9 and refuses nonsense", () => {
    expect(ratioOf(200, 113)).toBe(WIDE);
    expect(ratioOf(200, 150)).toBeCloseTo(4 / 3);
    expect(ratioOf(0, 113)).toBeNull();
    expect(ratioOf(undefined, undefined)).toBeNull();
  });

  it("asks by the /shorts/ address, the only one that tells portrait from wide", async () => {
    const fetchMock = vi.fn().mockResolvedValue({ ok: true, json: async () => ({ width: 113, height: 200 }) });
    vi.stubGlobal("fetch", fetchMock);
    expect(await fetchVideoRatio("abc123")).toBeCloseTo(9 / 16, 1);
    expect(decodeURIComponent(String(fetchMock.mock.calls[0]?.[0]))).toContain("youtube.com/shorts/abc123");
  });

  it("gives null when YouTube refuses or cannot be reached", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValueOnce({ ok: false }).mockRejectedValueOnce(new Error("offline")));
    expect(await fetchVideoRatio("abc123")).toBeNull();
    expect(await fetchVideoRatio("abc123")).toBeNull();
  });

  it("writes the clock", () => {
    expect(formatClock(0)).toBe("0:00");
    expect(formatClock(65.9)).toBe("1:05");
    expect(formatClock(3725)).toBe("1:02:05");
    expect(formatClock(Number.NaN)).toBe("0:00");
  });
});

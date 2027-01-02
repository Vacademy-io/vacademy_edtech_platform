// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { normalizeQuizAttemptLogs, type QuizAttemptLog } from "./get-quiz-slide-activity-logs";

const log = (id: string, endMs: number | null, extra: Partial<QuizAttemptLog> = {}): QuizAttemptLog => ({
  id,
  start_time: null,
  end_time: null,
  start_time_in_millis: endMs == null ? null : endMs - 1000,
  end_time_in_millis: endMs,
  percentage_watched: 100,
  status: null,
  ...extra,
});

describe("normalizeQuizAttemptLogs", () => {
  it("fills end_time / start_time from the *_in_millis the server sends", () => {
    const [a] = normalizeQuizAttemptLogs([log("a", Date.UTC(2026, 11, 10, 8, 11, 3))]);
    expect(a.end_time).toBe("2026-12-10T08:11:03.000Z");
    expect(a.start_time).toBe("2026-12-10T08:11:02.000Z");
  });

  it("returns the newest attempt first whatever order the server used", () => {
    const out = normalizeQuizAttemptLogs([
      log("oct", Date.UTC(2026, 9, 14)),
      log("dec", Date.UTC(2026, 11, 10)),
      log("nov", Date.UTC(2026, 10, 18)),
    ]);
    expect(out.map((l) => l.id)).toEqual(["dec", "nov", "oct"]);
  });

  it("keeps an end_time that is already there and tolerates missing times", () => {
    const out = normalizeQuizAttemptLogs([
      log("none", null),
      log("kept", Date.UTC(2026, 11, 1), { end_time: "2026-12-05T00:00:00.000Z" }),
    ]);
    expect(out[0].id).toBe("kept");
    expect(out[0].end_time).toBe("2026-12-05T00:00:00.000Z");
    expect(out[1].end_time).toBeNull();
  });
});

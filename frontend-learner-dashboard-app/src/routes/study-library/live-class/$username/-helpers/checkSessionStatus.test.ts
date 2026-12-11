import { afterEach, describe, expect, it, vi } from "vitest";
import { getActiveSessions, getSessionStatus } from "./checkSessionStatus";
import type { SessionDetails } from "../../-types/types";

const session = (
  start: string,
  lastEntry: string,
  timezone = "Asia/Kolkata",
  meetingDate = "2026-12-01"
): SessionDetails =>
  ({
    meeting_date: meetingDate,
    start_time: start,
    last_entry_time: lastEntry,
    timezone,
    waiting_room_time: 10,
  }) as unknown as SessionDetails;

describe("getSessionStatus", () => {
  afterEach(() => {
    vi.useRealTimers();
  });

  it("keeps a class that runs past midnight live after it starts", () => {
    // 14:30 IST on 2026-12-01; class 14:17 -> 00:47 (next day).
    vi.useFakeTimers();
    vi.setSystemTime(new Date("2026-12-01T09:00:00Z"));
    const status = getSessionStatus(session("14:17:00", "00:47:00"));
    expect(status.isLive).toBe(true);
    expect(status.isEnded).toBe(false);
    expect(status.sessionEndDate.toISOString()).toBe("2026-12-01T19:17:00.000Z");
  });

  it("ends a class that runs past midnight on the next day", () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date("2026-12-01T19:30:00Z")); // 01:00 IST on 2026-12-02
    expect(getSessionStatus(session("14:17:00", "00:47:00")).isEnded).toBe(true);
  });

  it("uses the class's own timezone, not the viewer's", () => {
    // Dubai class 23:15 -> 01:45; viewer clock is irrelevant, instants are absolute.
    vi.useFakeTimers();
    vi.setSystemTime(new Date("2026-12-01T20:00:00Z")); // 00:00 Dubai, 01:30 IST
    const status = getSessionStatus(session("23:15:00", "01:45:00", "Asia/Dubai"));
    expect(status.isLive).toBe(true);
    expect(status.sessionEndDate.toISOString()).toBe("2026-12-01T21:45:00.000Z");
  });

  it("lands on the right instant across a DST change that night", () => {
    // New York springs forward 2026-03-08 02:00 EST -> 03:00 EDT.
    // 23:00 EST -> 03:30 EDT next day = 07:30Z (a flat +24h would give 08:30Z).
    vi.useFakeTimers();
    vi.setSystemTime(new Date("2026-03-08T07:45:00Z"));
    const status = getSessionStatus(
      session("23:00:00", "03:30:00", "America/New_York", "2026-03-07")
    );
    expect(status.sessionEndDate.toISOString()).toBe("2026-03-08T07:30:00.000Z");
    expect(status.isEnded).toBe(true);
  });

  describe("India class, student in Dubai (IST is 1h30 ahead)", () => {
    const at = (utc: string) => {
      vi.useFakeTimers();
      vi.setSystemTime(new Date(utc));
    };

    it("normal class 16:30-17:20 IST = 15:00-15:50 Dubai", () => {
      at("2026-12-01T11:10:00Z"); // 15:10 Dubai
      expect(getSessionStatus(session("16:30:00", "17:20:00")).isLive).toBe(true);
      at("2026-12-01T11:55:00Z"); // 15:55 Dubai
      expect(getSessionStatus(session("16:30:00", "17:20:00")).isEnded).toBe(true);
    });

    it("class past midnight in India only: 23:00-00:30 IST = 21:30-23:00 Dubai", () => {
      at("2026-12-01T18:45:00Z"); // 22:45 Dubai, 00:15 IST next day
      const live = getSessionStatus(session("23:00:00", "00:30:00"));
      expect(live.isLive).toBe(true);
      expect(live.sessionEndDate.toISOString()).toBe("2026-12-01T19:00:00.000Z");
      at("2026-12-01T19:05:00Z"); // 23:05 Dubai
      expect(getSessionStatus(session("23:00:00", "00:30:00")).isEnded).toBe(true);
    });

    it("class past midnight in Dubai only: 01:00-02:00 IST = 23:30-00:30 Dubai", () => {
      // Not wrapped in IST, so the next-day rule must not touch it.
      at("2026-12-01T20:15:00Z"); // 00:15 Dubai 12-02, 01:45 IST 12-02
      const s = session("01:00:00", "02:00:00", "Asia/Kolkata", "2026-12-02");
      const live = getSessionStatus(s);
      expect(live.isLive).toBe(true);
      expect(live.sessionEndDate.toISOString()).toBe("2026-12-01T20:30:00.000Z");
    });
  });

  it("leaves a same-day class unchanged", () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date("2026-12-01T09:00:00Z"));
    const status = getSessionStatus(session("14:17:00", "14:47:00"));
    expect(status.isLive).toBe(true);
    expect(status.sessionEndDate.toISOString()).toBe("2026-12-01T09:17:00.000Z");
  });
});

describe("getActiveSessions", () => {
  afterEach(() => vi.useRealTimers());

  it("never offers a class held only in a room, so a message link cannot auto-join it", () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date("2026-12-01T09:00:00Z"));
    const held = (delivery_mode?: string) => ({ ...session("14:17:00", "14:47:00"), delivery_mode });
    const active = getActiveSessions([held("IN_PERSON"), held("BOTH"), held()]);
    expect(active.map((a) => a.session.delivery_mode)).toEqual(["BOTH", undefined]);
  });
});

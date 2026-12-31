import { describe, expect, it, vi } from "vitest";

// The stats function is pure; its module also pulls in the API clients, which need a browser.
vi.mock("./getAttendanceReport", () => ({ fetchAttendanceReport: vi.fn() }));
vi.mock("../get-batches", () => ({ useGetBatchesQuery: vi.fn() }));

import { computeAttendanceStats } from "./useAttendanceStats";
import type { ScheduleItem } from "./getAttendanceReport";

const cls = (
  meetingDate: string,
  attendanceStatus: ScheduleItem["attendanceStatus"],
  startTime = "09:00:00"
): ScheduleItem => ({
  accessLevel: "private",
  attendanceStatus,
  lastEntryTime: "10:00:00",
  meetingDate,
  scheduleId: `${meetingDate}-${startTime}-${attendanceStatus}`,
  sessionId: "s",
  sessionStatus: "LIVE",
  sessionTitle: "Class",
  startTime,
  subject: "Maths",
});

describe("computeAttendanceStats", () => {
  it("counts the percentage per class when a day has several classes", () => {
    const stats = computeAttendanceStats([
      cls("2020-03-02", "PRESENT", "09:00:00"),
      cls("2020-03-02", "ABSENT", "10:00:00"),
      cls("2020-03-02", "ABSENT", "11:00:00"),
      cls("2020-03-02", "ABSENT", "12:00:00"),
    ]);
    // One of four classes attended; the day itself still reads as a day present.
    expect(stats.attendancePercentage).toBe(25);
    expect(stats.presentDays).toBe(1);
    expect(stats.absentDays).toBe(0);
  });

  it("gives the same percentage as days when there is one class a day", () => {
    const stats = computeAttendanceStats([
      cls("2020-03-02", "PRESENT"),
      cls("2020-03-03", "ABSENT"),
      cls("2020-03-04", "UNMARKED"),
      cls("2020-03-05", "PRESENT"),
    ]);
    expect(stats.attendancePercentage).toBe(50);
    expect(stats.totalClassDays).toBe(4);
  });

  it("leaves out classes that have not happened yet", () => {
    const stats = computeAttendanceStats([
      cls("2020-03-02", "PRESENT"),
      cls("2999-01-01", "UNMARKED"),
    ]);
    expect(stats.attendancePercentage).toBe(100);
  });
});

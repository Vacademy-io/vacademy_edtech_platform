import { describe, expect, it } from "vitest";

import { countdown, endingKind, endingView, fractionLeft, optionLetter, percentOf, secondsLeft, wholeMinutes } from "./format";

describe("what the end screen says", () => {
  const given = { title: "end.title", plain: null, nobody: false, early: false };

  it("shows results for a class that was taught, and says when it stopped early", () => {
    expect(endingView("completed", "ended", true, true)).toEqual(given);
    expect(endingView("time_limit", "ended", true, false)).toEqual(given);
    for (const reason of ["ended_by_staff", "room_down", "stopped", "error"]) {
      expect(endingView(reason, "ended", true, true)).toEqual({ ...given, early: true });
    }
    // called off in the middle: the heading says so, and its report is still shown
    expect(endingView("cancelled", "ended", true, false)).toEqual({ ...given, title: "end.cancelledTitle", early: true });
  });

  it("says one plain thing for a class none of which was taught", () => {
    expect(endingView("cancelled", "ended", false, false)).toEqual({ ...given, title: "end.cancelledTitle", plain: "cancelled" });
    expect(endingView("rescheduled", "ended", false, false)).toEqual({ ...given, title: "end.movedTitle", plain: "moved" });
    for (const reason of ["no_lesson", "credits", "error", "ended_by_staff", "room_down"]) {
      expect(endingView(reason, "ended", false, false)).toEqual({ ...given, title: "end.notGivenTitle", plain: "notGiven" });
    }
    // the server's word stands even when this device still holds something of the class
    expect(endingView("credits", "ended", false, true).plain).toBe("notGiven");
    expect(endingView("nobody_came", "ended", false, false)).toEqual({ ...given, nobody: true });
    expect(endingView("missed", "missed", false, false)).toEqual({ ...given, nobody: true });
  });

  it("goes by what this device has when the server did not say", () => {
    // results on this device: it was taught
    expect(endingView("cancelled", "ended", null, true)).toEqual({ ...given, title: "end.cancelledTitle", early: true });
    expect(endingView("error", "ended", null, true)).toEqual({ ...given, early: true });
    expect(endingView("rescheduled", "ended", null, true)).toEqual(given);
    // none: the reason decides
    expect(endingView("cancelled", "ended", null, false).plain).toBe("cancelled");
    expect(endingView("credits", "ended", null, false).plain).toBe("notGiven");
    expect(endingView("room_down", "ended", null, false)).toEqual({ ...given, early: true });
    expect(endingView(null, "ended", null, false)).toEqual(given);
    expect(endingView(null, "cancelled", null, false).plain).toBe("cancelled");
  });
});

describe("how a class ended, as a learner is told", () => {
  it("tells a class that was given from one that did not take place", () => {
    for (const reason of ["completed", "ended_by_staff", "time_limit", "empty", "stopped", "room_down", "something new", null]) {
      expect(endingKind(reason, "ended")).toBe("given");
    }
    expect(endingKind("nobody_came", null)).toBe("nobody");
    expect(endingKind(null, "missed")).toBe("nobody");
    expect(endingKind("cancelled", "ended")).toBe("cancelled");
    expect(endingKind(null, "cancelled")).toBe("cancelled");
    expect(endingKind("rescheduled", "ended")).toBe("moved");
    // why it could not be given is never told apart for a learner
    for (const reason of ["no_lesson", "credits", "error"]) expect(endingKind(reason, "ended")).toBe("notGiven");
    // the class's own word comes before the door's
    expect(endingKind("completed", "cancelled")).toBe("given");
  });

  it("takes the server's word on whether any of it was taught", () => {
    // it began, then broke: it was given, as far as it went
    for (const reason of ["error", "room_down", "stopped", "nobody_came", "rescheduled", null]) {
      expect(endingKind(reason, "ended", true)).toBe("given");
    }
    // closed in its lobby: nothing was taught, whatever the reason says
    for (const reason of ["ended_by_staff", "room_down", "stopped", "time_limit", null]) {
      expect(endingKind(reason, "ended", false)).toBe("notGiven");
    }
    // called off stays called off, before or in the middle; nobody came stays nobody came
    expect(endingKind("cancelled", "ended", true)).toBe("cancelled");
    expect(endingKind("cancelled", "ended", false)).toBe("cancelled");
    expect(endingKind("nobody_came", "ended", false)).toBe("nobody");
    expect(endingKind("rescheduled", "ended", false)).toBe("moved");
  });
});

describe("times on the class screen", () => {
  it("shows a countdown that reaches 0 only when the time is really over", () => {
    expect(countdown(23_000)).toBe("0:23");
    expect(countdown(22_001)).toBe("0:23");
    expect(countdown(1)).toBe("0:01");
    expect(countdown(0)).toBe("0:00");
    expect(countdown(-500)).toBe("0:00");
    expect(countdown(725_000)).toBe("12:05");
    expect(countdown(3_729_000)).toBe("1:02:09");
    expect(secondsLeft(4_999)).toBe(5);
  });

  it("rounds time spent to minutes, never to nothing", () => {
    expect(wholeMinutes(318_883)).toBe(5);
    expect(wholeMinutes(10_000)).toBe(1);
    expect(wholeMinutes(0)).toBe(0);
  });

  it("keeps shares and fractions inside their range", () => {
    expect(percentOf(2, 3)).toBe(67);
    expect(percentOf(1, 0)).toBe(0);
    expect(percentOf(5, 3)).toBe(100);
    expect(fractionLeft(5_000, 10_000)).toBe(0.5);
    expect(fractionLeft(12_000, 10_000)).toBe(1);
    expect(fractionLeft(-1, 10_000)).toBe(0);
    expect(fractionLeft(1, 0)).toBe(0);
    expect(optionLetter(2)).toBe("C");
  });
});

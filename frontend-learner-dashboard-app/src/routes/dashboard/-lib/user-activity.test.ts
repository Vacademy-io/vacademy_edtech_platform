import { describe, expect, it } from "vitest";
import { asUserActivity } from "./user-activity";

const DAY = {
  activity_date: "2026-12-24T00:00:00.000Z",
  time_spent_by_user_millis: 1_800_000,
  avg_time_spent_by_batch_millis: 900_000,
};

describe("asUserActivity", () => {
  it("passes a well-formed list through unchanged", () => {
    const reply = [DAY, { ...DAY, activity_date: "2026-12-25T00:00:00.000Z", time_spent_by_user_millis: 0 }];
    expect(asUserActivity(reply)).toEqual(reply);
  });

  it("keeps fields it does not know about", () => {
    expect(asUserActivity([{ ...DAY, extra: "kept" }])).toEqual([{ ...DAY, extra: "kept" }]);
  });

  // The home page crashed with "userActivity.some is not a function" on these.
  it.each([
    ["an empty object", {}],
    ["an error body", { ex: "Something went wrong", responseCode: "500" }],
    ["a wrapper with no list", { data: { days: [DAY] } }],
    ["a page of HTML", "<!doctype html><html></html>"],
    ["null", null],
    ["undefined", undefined],
    ["a number", 0],
  ])("answers %s with no activity", (_name, reply) => {
    const days = asUserActivity(reply);
    expect(days).toEqual([]);
    // What every reader of the list does first.
    expect(days.some((day) => day.time_spent_by_user_millis > 0)).toBe(false);
  });

  it("reads a list sent under `data`", () => {
    expect(asUserActivity({ data: [DAY] })).toEqual([DAY]);
  });

  it("leaves out entries that are not days", () => {
    expect(asUserActivity([null, "x", 3, DAY, {}, { activity_date: "" }, { activity_date: 20261225 }])).toEqual([DAY]);
  });

  it("reads missing or unusable times as zero and numeric strings as numbers", () => {
    expect(
      asUserActivity([
        { activity_date: "2026-12-24" },
        { activity_date: "2026-12-25", time_spent_by_user_millis: "1200", avg_time_spent_by_batch_millis: null },
        { activity_date: "2026-12-26", time_spent_by_user_millis: Number.NaN, avg_time_spent_by_batch_millis: "abc" },
      ]),
    ).toEqual([
      { activity_date: "2026-12-24", time_spent_by_user_millis: 0, avg_time_spent_by_batch_millis: 0 },
      { activity_date: "2026-12-25", time_spent_by_user_millis: 1200, avg_time_spent_by_batch_millis: 0 },
      { activity_date: "2026-12-26", time_spent_by_user_millis: 0, avg_time_spent_by_batch_millis: 0 },
    ]);
  });

  it("gives every day a date the streak can read", () => {
    for (const day of asUserActivity([DAY, { time_spent_by_user_millis: 5 }, { activity_date: null }])) {
      expect(day.activity_date.slice(0, 10)).toBe("2026-12-24");
    }
  });
});

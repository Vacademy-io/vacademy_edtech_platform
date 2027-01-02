import type { UserActivity, UserActivityArray } from "../-types/dashboard-data-types";

/** A number the server sent, as a number: a numeric string counts, anything else is 0. */
function millis(value: unknown): number {
  const n = typeof value === "string" && value.trim() !== "" ? Number(value) : value;
  return typeof n === "number" && Number.isFinite(n) ? n : 0;
}

/**
 * The activity service's reply as a list of days.
 *
 * The chart, the table and the streak all walk this list (`.some`, `.map`,
 * `activity_date.slice`). A reply of any other shape (an empty object, an error
 * body sent with status 200, a proxy's HTML page) used to reach them as it
 * came and took the whole home page to the crash screen. Here it becomes "no
 * activity", and a day without a date is left out, so each of them shows its
 * empty state instead.
 */
export function asUserActivity(reply: unknown): UserActivityArray {
  // The list itself, or the same list under `data`.
  const list = Array.isArray(reply) ? reply : (reply as { data?: unknown } | null | undefined)?.data;
  if (!Array.isArray(list)) return [];
  const days: UserActivityArray = [];
  for (const day of list) {
    if (!day || typeof day !== "object") continue;
    const record = day as Record<string, unknown>;
    if (typeof record.activity_date !== "string" || !record.activity_date) continue;
    days.push({
      ...(day as UserActivity),
      activity_date: record.activity_date,
      time_spent_by_user_millis: millis(record.time_spent_by_user_millis),
      avg_time_spent_by_batch_millis: millis(record.avg_time_spent_by_batch_millis),
    });
  }
  return days;
}

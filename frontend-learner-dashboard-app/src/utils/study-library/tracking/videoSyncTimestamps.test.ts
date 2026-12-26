import { describe, expect, it } from "vitest";
import { calculateAndUpdateTimestamps } from "./calculateAndUpdateTimestamps";
import { mergeAfterSync } from "./mergeAfterSync";
import { toReportableDurationMs } from "./toReportableDurationMs";

type Activity = Parameters<typeof calculateAndUpdateTimestamps>[0];

const activity = (over: Partial<Activity> = {}): Activity => ({
    id: "slide",
    activity_id: "a",
    source: "VIDEO",
    source_id: "v",
    start_time: 1,
    end_time: 2,
    duration: "60",
    timestamps: [],
    percentage_watched: "0",
    sync_status: "STALE",
    current_start_time: "1:40",
    current_start_time_in_epoch: 1_796_360_000_000,
    new_activity: true,
    ...over,
});

const segment = (id: string, start: number, end: number) => ({
    id,
    start_time: "0:00",
    end_time: "0:00",
    start,
    end,
});

// Players that do not report the segment in progress (YouTube, uploaded files).
describe("calculateAndUpdateTimestamps", () => {
    it("places the segment in progress at its video position", () => {
        const [open] = calculateAndUpdateTimestamps(activity()).timestamps;
        expect(open).toMatchObject({ start: 100_000, end: 160_000, is_open: true });
    });

    it("lets that segment keep growing across syncs", () => {
        const first = calculateAndUpdateTimestamps(activity());
        const second = calculateAndUpdateTimestamps({ ...first, duration: "180" });
        expect(second.timestamps).toHaveLength(1);
        expect(second.timestamps[0]).toMatchObject({
            id: first.timestamps[0]!.id,
            start: 100_000,
            end: 280_000,
        });
    });

    it("only counts watch time no finished segment accounts for", () => {
        const result = calculateAndUpdateTimestamps(
            activity({ duration: "90", timestamps: [segment("done", 0, 60_000)] }),
        );
        expect(result.timestamps.at(-1)).toMatchObject({ start: 100_000, end: 130_000 });
    });

    it("drops clock-time segments stored by older versions", () => {
        const result = calculateAndUpdateTimestamps(
            activity({
                current_start_time: "",
                timestamps: [segment("old", 1_796_360_000_000, 1_796_360_060_000)],
            }),
        );
        expect(result.timestamps).toEqual([]);
    });

    it("uses the segment the player reports", () => {
        const result = calculateAndUpdateTimestamps(
            activity({ open_segment: segment("live", 5_000, 9_000) }),
        );
        expect(result.timestamps).toEqual([{ ...segment("live", 5_000, 9_000), is_open: true }]);
    });

    it("adds nothing when the player reports it is paused", () => {
        expect(calculateAndUpdateTimestamps(activity({ open_segment: null })).timestamps).toEqual([]);
    });
});

describe("mergeAfterSync", () => {
    const read = activity({ timestamps: [segment("s", 0, 10_000)] });
    const snapshot = new Map([["a", JSON.stringify(read)]]);
    const synced: Activity = { ...read, sync_status: "SYNCED", new_activity: false };

    it("stores the sync result when nothing changed meanwhile", () => {
        expect(mergeAfterSync(snapshot, [synced], [read])).toEqual([synced]);
    });

    it("keeps what was recorded during the request, still to be synced", () => {
        const newer = { ...read, timestamps: [segment("s", 0, 25_000)] };
        const [merged] = mergeAfterSync(snapshot, [synced], [newer]);
        expect(merged).toMatchObject({ sync_status: "STALE", new_activity: false });
        expect(merged!.timestamps).toEqual(newer.timestamps);
    });

    it("keeps activities started during the request", () => {
        const added = activity({ activity_id: "b" });
        expect(mergeAfterSync(snapshot, [synced], [read, added])).toEqual([synced, added]);
    });

    it("does not make a posted activity new again", () => {
        expect(mergeAfterSync(snapshot, [read], [synced])[0]!.new_activity).toBe(false);
    });
});

describe("toReportableDurationMs", () => {
    it("converts the player's seconds to millis", () => {
        expect(toReportableDurationMs(546.2)).toBe(546_200);
    });

    it("reports nothing until the length is known, or for an endless stream", () => {
        for (const seconds of [0, -1, Number.NaN, Number.POSITIVE_INFINITY]) {
            expect(toReportableDurationMs(seconds)).toBeUndefined();
        }
    });
});

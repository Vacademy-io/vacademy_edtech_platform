import { ActivitySchema } from "@/schemas/study-library/youtube-video-tracking-schema";
import { z } from "zod";
import { mergeTimestampsById } from "./watchSegment";

type Activity = z.infer<typeof ActivitySchema>;

/**
 * What to store once a sync pass finishes.
 *
 * @param snapshot activities as the pass read them, by activity id
 * @param results  what the pass wants to keep, with updated sync flags
 * @param latest   what is in storage now
 */
export const mergeAfterSync = (
    snapshot: Map<string, string>,
    results: Activity[],
    latest: Activity[],
): Activity[] =>
    latest.flatMap((stored) => {
        const before = snapshot.get(stored.activity_id);
        const result = results.find((a) => a.activity_id === stored.activity_id);
        // Added while the pass was running.
        if (before === undefined) return [stored];
        // Untouched meanwhile: the pass decides, including dropping it.
        if (JSON.stringify(stored) === before) return result ? [result] : [];
        if (!result) return [stored];
        // Recorded more meanwhile: keep it, still waiting to be synced.
        return [
            {
                ...stored,
                // Once posted, an activity never goes back to being new.
                new_activity: stored.new_activity && result.new_activity,
                timestamps: mergeTimestampsById(result.timestamps, stored.timestamps),
            },
        ];
    });

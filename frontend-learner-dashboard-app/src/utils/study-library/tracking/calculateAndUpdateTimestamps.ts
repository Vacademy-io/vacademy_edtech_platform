// src/utils/study-library/tracking/calculateAndUpdateTimestamps.ts
import { v4 as uuidv4 } from "uuid";
import { convertTimeToSeconds } from "./convertTimeToSeconds";
import { formatVideoTime } from "./formatVideoTime";
import { ActivitySchema, TimestampSchema } from "@/schemas/study-library/youtube-video-tracking-schema";
import { z } from "zod";

type Activity = z.infer<typeof ActivitySchema>;
type Timestamp = z.infer<typeof TimestampSchema>;

// Video positions stay far below this; clock times in millis are far above it.
const CLOCK_TIME_FLOOR_MS = 1e11;

const isVideoPosition = (t: Timestamp) => t.start < CLOCK_TIME_FLOOR_MS && t.end < CLOCK_TIME_FLOOR_MS;

/**
 * For players that do not report the segment in progress: it began at
 * `current_start_time` and has run for the watch time no finished segment
 * accounts for.
 */
const estimateOpenSegment = (activity: Activity, timestamps: Timestamp[]): Timestamp | null => {
    if (!activity.current_start_time) return null;

    // An earlier copy of the segment in progress must not count as finished,
    // otherwise it stops growing after the first sync.
    const finishedMs = timestamps
        .filter((t) => !t.is_open)
        .reduce((sum, t) => sum + (t.end - t.start), 0);
    const remainingMs = parseInt(activity.duration) * 1000 - finishedMs;
    if (!(remainingMs > 0)) return null;

    const start = convertTimeToSeconds(activity.current_start_time) * 1000;
    const end = start + remainingMs;
    const previous = timestamps.find((t) => t.is_open && t.start === start);
    return {
        id: previous?.id ?? uuidv4(),
        start_time: formatVideoTime(start / 1000),
        end_time: formatVideoTime(end / 1000),
        start,
        end,
    };
};

/** Adds the segment still being watched, so a sync during playback includes it. */
export const calculateAndUpdateTimestamps = (activity: Activity): Activity => {
    // Older app versions stored the segment in progress as clock times.
    const timestamps = activity.timestamps.filter(isVideoPosition);
    const open =
        activity.open_segment !== undefined
            ? activity.open_segment
            : estimateOpenSegment(activity, timestamps);

    if (!open || !(open.end > open.start)) return { ...activity, timestamps };

    return {
        ...activity,
        timestamps: [...timestamps.filter((t) => t.id !== open.id), { ...open, is_open: true }],
    };
};

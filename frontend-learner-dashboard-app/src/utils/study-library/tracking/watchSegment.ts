import { formatVideoTime } from "./formatVideoTime";

/** The stretch of a video being watched right now. Positions are in millis. */
export interface WatchSegment {
    id: string;
    start: number;
    end: number;
    /** Clock time at which `end` was last reported by the player. */
    seenAt: number;
}

const MAX_PLAYBACK_RATE = 2;
const FORWARD_TOLERANCE_MS = 2000;
const REWIND_TOLERANCE_MS = 1000;

export const startSegment = (id: string, positionMs: number, now: number): WatchSegment => {
    const position = Math.round(positionMs);
    return { id, start: position, end: position, seenAt: now };
};

/**
 * Moves the segment forward to the player's new position. Returns null when
 * playback alone could not have reached that position, which means the learner
 * seeked: the caller closes this segment and starts another.
 */
export const extendSegment = (
    segment: WatchSegment,
    positionMs: number,
    now: number,
): WatchSegment | null => {
    const moved = positionMs - segment.end;
    const reachable = (now - segment.seenAt) * MAX_PLAYBACK_RATE + FORWARD_TOLERANCE_MS;
    if (moved < -REWIND_TOLERANCE_MS || moved > reachable) return null;
    return { ...segment, end: Math.max(segment.end, Math.round(positionMs)), seenAt: now };
};

export const toTimestamp = ({ id, start, end }: Pick<WatchSegment, "id" | "start" | "end">) => ({
    id,
    start_time: formatVideoTime(start / 1000),
    end_time: formatVideoTime(end / 1000),
    start,
    end,
});

/** Later entries win, so a segment that has grown replaces its older copy. */
export const mergeTimestampsById = <T extends { id: string }>(...lists: T[][]): T[] => {
    const byId = new Map<string, T>();
    for (const list of lists) {
        for (const timestamp of list) byId.set(timestamp.id, timestamp);
    }
    return Array.from(byId.values());
};

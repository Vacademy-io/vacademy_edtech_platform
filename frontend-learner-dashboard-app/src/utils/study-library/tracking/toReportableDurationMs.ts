/**
 * Video length to send with watch data, in millis. The server uses it to fill in
 * a video slide that was saved without a length. Undefined while the player does
 * not know it yet, or for a stream that has no end.
 */
export const toReportableDurationMs = (seconds: number): number | undefined =>
    Number.isFinite(seconds) && seconds > 0 ? Math.round(seconds * 1000) : undefined;

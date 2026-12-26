package vacademy.io.admin_core_service.features.browser_policy_report;

/**
 * Caps how many report lines one pod writes: at most {@code maxPerWindow} per one-minute
 * window. Lines past the cap are counted, and the count is handed back once, on the first
 * call after the window ends, so it can be logged as one line.
 */
public final class BrowserPolicyReportLimiter {

    static final long WINDOW_MS = 60_000L;

    private final int maxPerWindow;
    private long windowStart = Long.MIN_VALUE;
    private int used;
    private long dropped;

    public BrowserPolicyReportLimiter(int maxPerWindow) {
        this.maxPerWindow = maxPerWindow;
    }

    /** Outcome of one {@link #admit} call. */
    public record Decision(boolean allowed, long droppedInLastWindow) {
    }

    public synchronized Decision admit(long nowMillis) {
        long droppedBefore = 0;
        if (windowStart == Long.MIN_VALUE || nowMillis - windowStart >= WINDOW_MS || nowMillis < windowStart) {
            droppedBefore = dropped;
            windowStart = nowMillis;
            used = 0;
            dropped = 0;
        }
        if (used < maxPerWindow) {
            used++;
            return new Decision(true, droppedBefore);
        }
        dropped++;
        return new Decision(false, droppedBefore);
    }
}

package vacademy.io.notification_service.features.send.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * How much admin bulk email the whole platform may send in any 24 hours.
 *
 * <p>The email provider allows a fixed number of emails a day for everything we send. If blasts used
 * it up, OTP, enrollment and workflow mail would be refused for the rest of the day, so blasts stop
 * at {@code daily-cap} and the rest is kept for that mail. A blast that reaches the cap pauses and
 * carries on by itself once the oldest hour of sending leaves the 24-hour window.
 *
 * <p>Counts are per hour in {@code bulk_email_hourly_usage}, so they survive restarts and deploys. The
 * window sums 25 hourly rows (this hour and the 24 before it), which errs on the side of counting an
 * hour too much rather than too little.
 */
@Service
@Slf4j
public class BulkEmailDailyBudget {

    static final int WINDOW_HOURS = 25;

    /** Adds the emails to this hour's row, but only while the window stays within the cap. */
    private static final String RESERVE = """
            INSERT INTO bulk_email_hourly_usage (hour_start, sent, updated_at)
            SELECT ?, ?, CURRENT_TIMESTAMP
            WHERE (SELECT COALESCE(SUM(sent), 0) FROM bulk_email_hourly_usage WHERE hour_start >= ?) + ? <= ?
            ON CONFLICT (hour_start) DO UPDATE
                SET sent = bulk_email_hourly_usage.sent + EXCLUDED.sent, updated_at = CURRENT_TIMESTAMP
            RETURNING sent
            """;

    private final JdbcTemplate jdbc;
    private final int dailyCap;

    public BulkEmailDailyBudget(JdbcTemplate jdbc, @Value("${notification.bulk-email.daily-cap:120000}") int dailyCap) {
        this.jdbc = jdbc;
        this.dailyCap = Math.max(0, dailyCap);
    }

    /** True when this many more blast emails fit in the last 24 hours; they are then counted. */
    public boolean tryReserve(int emails) {
        if (dailyCap == 0 || emails <= 0) {
            return true;
        }
        LocalDateTime hour = LocalDateTime.now().truncatedTo(ChronoUnit.HOURS);
        List<Integer> rows = jdbc.query(RESERVE, (rs, i) -> rs.getInt(1), Timestamp.valueOf(hour), emails,
                Timestamp.valueOf(windowStart(hour)), emails, dailyCap);
        if (rows.isEmpty()) {
            log.warn("Bulk email daily cap of {} reached; blasts pause until the window frees up", dailyCap);
            return false;
        }
        return true;
    }

    /** True when at least one chunk of blast email fits again. */
    public boolean hasRoom(int emails) {
        return dailyCap == 0 || sentInWindow() + emails <= dailyCap;
    }

    /** About how long until {@code emails} more fit, or zero when they already do. */
    public Duration timeUntilRoomFor(int emails) {
        if (dailyCap == 0) {
            return Duration.ZERO;
        }
        LocalDateTime hour = LocalDateTime.now().truncatedTo(ChronoUnit.HOURS);
        List<Bucket> buckets = jdbc.query(
                "SELECT hour_start, sent FROM bulk_email_hourly_usage WHERE hour_start >= ? ORDER BY hour_start",
                (rs, i) -> new Bucket(rs.getTimestamp(1).toLocalDateTime(), rs.getLong(2)),
                Timestamp.valueOf(windowStart(hour)));
        LocalDateTime freeAt = freeAt(buckets, emails, dailyCap);
        if (freeAt == null) {
            return Duration.ZERO;
        }
        Duration left = Duration.between(LocalDateTime.now(), freeAt);
        return left.isNegative() ? Duration.ZERO : left;
    }

    /** Drops hourly rows long out of the window. */
    public void deleteOldRows() {
        jdbc.update("DELETE FROM bulk_email_hourly_usage WHERE hour_start < ?",
                Timestamp.valueOf(LocalDateTime.now().minusDays(3)));
    }

    private int sentInWindow() {
        LocalDateTime hour = LocalDateTime.now().truncatedTo(ChronoUnit.HOURS);
        Integer sent = jdbc.queryForObject(
                "SELECT COALESCE(SUM(sent), 0) FROM bulk_email_hourly_usage WHERE hour_start >= ?",
                Integer.class, Timestamp.valueOf(windowStart(hour)));
        return sent == null ? 0 : sent;
    }

    static LocalDateTime windowStart(LocalDateTime hour) {
        return hour.minusHours(WINDOW_HOURS - 1);
    }

    /** One hour of blast sending. */
    record Bucket(LocalDateTime hourStart, long sent) {
    }

    /**
     * When the window first has room for {@code emails}: hours (oldest first) leave the window one by
     * one, WINDOW_HOURS after they started. Null when there is room already.
     */
    static LocalDateTime freeAt(List<Bucket> buckets, int emails, int cap) {
        long total = buckets.stream().mapToLong(Bucket::sent).sum();
        if (total + emails <= cap) {
            return null;
        }
        for (Bucket bucket : buckets) {
            total -= bucket.sent();
            if (total + emails <= cap) {
                return bucket.hourStart().plusHours(WINDOW_HOURS);
            }
        }
        return null;
    }
}

package vacademy.io.admin_core_service.features.live_session.util;

import java.sql.Time;
import java.time.Duration;
import java.time.LocalTime;

/**
 * Length of a class slot stored as {@code session_schedules.start_time} →
 * {@code last_entry_time}.
 *
 * <p>Both columns are time-of-day only, tied to one {@code meeting_date}. A class that runs past
 * midnight (14:17 → 00:47) is therefore stored with its end <em>before</em> its start, and a
 * plain {@code end - start} comes out negative. The slot really ends on the next day, so a
 * negative difference gets 24 hours added.
 *
 * <p>The SQL side uses the same rule: the end timestamp is
 * {@code meeting_date + last_entry_time}, plus one day when {@code last_entry_time < start_time}.
 */
public final class ScheduleWindow {

    private static final long SECONDS_PER_DAY = 24 * 60 * 60;

    private ScheduleWindow() {
    }

    /**
     * Whole minutes from {@code start} to {@code lastEntry}, or {@code null} when either is
     * missing. An end before the start counts as the next day; equal times give 0. The day is
     * added in seconds before rounding down, so a time with seconds matches the SQL rule.
     */
    public static Long minutes(LocalTime start, LocalTime lastEntry) {
        if (start == null || lastEntry == null) {
            return null;
        }
        long seconds = Duration.between(start, lastEntry).getSeconds();
        if (seconds < 0) {
            seconds += SECONDS_PER_DAY;
        }
        return seconds / 60;
    }

    /** {@link #minutes(LocalTime, LocalTime)} for the JDBC {@link Time} the entities carry. */
    public static Long minutes(Time start, Time lastEntry) {
        if (start == null || lastEntry == null) {
            return null;
        }
        return minutes(start.toLocalTime(), lastEntry.toLocalTime());
    }
}

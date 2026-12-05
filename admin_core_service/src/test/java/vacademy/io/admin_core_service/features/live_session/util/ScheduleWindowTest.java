package vacademy.io.admin_core_service.features.live_session.util;

import org.junit.jupiter.api.Test;

import java.sql.Time;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ScheduleWindowTest {

    @Test
    void sameDaySlot() {
        assertEquals(30L, ScheduleWindow.minutes(LocalTime.of(14, 17), LocalTime.of(14, 47)));
    }

    @Test
    void slotPastMidnightEndsNextDay() {
        // 2026-12-01: a class saved 14:17 -> 00:47 vanished from the Live tab.
        assertEquals(630L, ScheduleWindow.minutes(LocalTime.of(14, 17), LocalTime.of(0, 47)));
        assertEquals(75L, ScheduleWindow.minutes(LocalTime.of(23, 30), LocalTime.of(0, 45)));
    }

    @Test
    void secondsAreAddedBeforeRoundingDown() {
        // 23:30:30 -> 00:45:00 is 74m30s, not 75 minutes.
        assertEquals(74L, ScheduleWindow.minutes(LocalTime.of(23, 30, 30), LocalTime.of(0, 45)));
        // Same-day: rounds down like the old Duration.toMinutes().
        assertEquals(29L, ScheduleWindow.minutes(LocalTime.of(10, 0, 30), LocalTime.of(10, 30)));
    }

    @Test
    void equalTimesAreZero() {
        assertEquals(0L, ScheduleWindow.minutes(LocalTime.of(10, 0), LocalTime.of(10, 0)));
    }

    @Test
    void missingSideIsNull() {
        assertNull(ScheduleWindow.minutes((LocalTime) null, LocalTime.of(10, 0)));
        assertNull(ScheduleWindow.minutes(LocalTime.of(10, 0), (LocalTime) null));
        assertNull(ScheduleWindow.minutes((Time) null, Time.valueOf("10:00:00")));
    }

    @Test
    void jdbcTimeOverload() {
        assertEquals(630L, ScheduleWindow.minutes(Time.valueOf("14:17:00"), Time.valueOf("00:47:00")));
    }
}

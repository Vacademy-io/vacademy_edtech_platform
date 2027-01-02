package vacademy.io.admin_core_service.features.live_session.util;

import org.junit.jupiter.api.Test;

import java.sql.Time;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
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

    @Test
    void notOverUntilTheEndOfTheSlotInTheClassTimezone() {
        java.time.ZoneId ist = java.time.ZoneId.of("Asia/Kolkata");
        java.util.Date day = java.sql.Date.valueOf("2026-12-30");
        java.sql.Time from = java.sql.Time.valueOf("19:30:00");
        java.sql.Time to = java.sql.Time.valueOf("20:30:00");
        assertTrue(ScheduleWindow.notOver(day, from, to, ist, java.time.Instant.parse("2026-12-29T16:05:00Z")));
        assertTrue(ScheduleWindow.notOver(day, from, to, ist, java.time.Instant.parse("2026-12-30T14:59:59Z")));
        assertFalse(ScheduleWindow.notOver(day, from, to, ist, java.time.Instant.parse("2026-12-30T15:00:00Z")));
        // Past midnight: 23:30 to 00:30 ends on the next day.
        assertTrue(ScheduleWindow.notOver(day, java.sql.Time.valueOf("23:30:00"), java.sql.Time.valueOf("00:30:00"),
                ist, java.time.Instant.parse("2026-12-30T18:45:00Z")));
        assertFalse(ScheduleWindow.notOver(day, from, null, ist, java.time.Instant.EPOCH));
    }
}

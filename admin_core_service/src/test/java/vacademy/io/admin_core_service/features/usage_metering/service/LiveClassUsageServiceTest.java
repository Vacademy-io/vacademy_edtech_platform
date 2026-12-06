package vacademy.io.admin_core_service.features.usage_metering.service;

import org.junit.jupiter.api.Test;

import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class LiveClassUsageServiceTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Instant NOW = LocalDateTime.of(2026, 12, 5, 12, 0).atZone(IST).toInstant();

    private static LiveClassUsageService.ClassRow row(String date, String start, String end,
                                                      String sessionStatus, String scheduleStatus) {
        LiveClassUsageService.ClassRow r = new LiveClassUsageService.ClassRow();
        r.scheduleId = "s";
        r.meetingDate = Date.valueOf(LocalDate.parse(date));
        r.startTime = Time.valueOf(start + ":00");
        r.endTime = end == null ? null : Time.valueOf(end + ":00");
        r.timezone = "Asia/Kolkata";
        r.sessionStatus = sessionStatus;
        r.scheduleStatus = scheduleStatus;
        return r;
    }

    @Test
    void publishedPastClassCountsAsScheduled() {
        var c = LiveClassUsageService.evaluate(row("2026-12-04", "16:00", "17:00", "LIVE", "ACTIVE"), IST, NOW);
        assertNotNull(c);
        assertEquals("scheduled", c.reason);
    }

    @Test
    void futureClassDoesNotCount() {
        assertNull(LiveClassUsageService.evaluate(row("2026-12-05", "16:00", "17:00", "LIVE", "LIVE"), IST, NOW));
    }

    @Test
    void deletedWithoutProofDoesNotCount() {
        assertNull(LiveClassUsageService.evaluate(row("2026-12-04", "16:00", "17:00", "LIVE", "DELETED"), IST, NOW));
    }

    @Test
    void deletedWithAttendanceCounts() {
        var r = row("2026-12-04", "16:00", "17:00", "DELETED", "DELETED");
        r.hasAttendance = true;
        var c = LiveClassUsageService.evaluate(r, IST, NOW);
        assertNotNull(c);
        assertEquals("attendance", c.reason);
    }

    @Test
    void deletedAfterStartCountsButDeletedBeforeDoesNot() {
        var after = row("2026-12-04", "16:00", "17:00", "LIVE", "DELETED");
        // 2026-12-04 11:00 UTC = 16:30 IST, after the 16:00 start
        after.scheduleDeletedAt = Timestamp.valueOf(LocalDateTime.of(2026, 12, 4, 11, 0));
        assertEquals("deleted_after_start", LiveClassUsageService.evaluate(after, IST, NOW).reason);

        var before = row("2026-12-04", "16:00", "17:00", "LIVE", "DELETED");
        before.scheduleDeletedAt = Timestamp.valueOf(LocalDateTime.of(2026, 12, 4, 9, 0)); // 14:30 IST
        assertNull(LiveClassUsageService.evaluate(before, IST, NOW));
    }

    @Test
    void classPastMidnightAndMissingEnd() {
        var late = LiveClassUsageService.evaluate(row("2026-12-03", "23:30", "00:30", "LIVE", "LIVE"), IST, NOW);
        assertEquals(60, java.time.Duration.between(late.start, late.end).toMinutes());
        var noEnd = LiveClassUsageService.evaluate(row("2026-12-03", "10:00", null, "LIVE", "LIVE"), IST, NOW);
        assertEquals(60, java.time.Duration.between(noEnd.start, noEnd.end).toMinutes());
    }

    @Test
    void draftSessionNeedsProof() {
        assertNull(LiveClassUsageService.evaluate(row("2026-12-04", "16:00", "17:00", "DRAFT", "LIVE"), IST, NOW));
        var quoted = LiveClassUsageService.evaluate(row("2026-12-04", "16:00", "17:00", "'LIVE'", "LIVE"), IST, NOW);
        assertEquals("scheduled", quoted.reason);
    }
}

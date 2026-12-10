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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    private static long billed(String... slots) {
        java.util.List<LiveClassUsageService.CountedClass> list = new java.util.ArrayList<>();
        for (String slot : slots) {
            String[] p = slot.split("-");
            list.add(LiveClassUsageService.evaluate(row("2026-12-04", p[0], p[1], "LIVE", "LIVE"), IST, NOW));
        }
        list.sort(java.util.Comparator.comparing(c -> c.start));
        return LiveClassUsageService.serverWindows(list).stream()
                .mapToLong(w -> java.time.Duration.between(w[0], w[1]).toMinutes()).sum();
    }

    @Test
    void paddingOnceADayAndLongGapsNotCharged() {
        // 4 PM - 10 PM continuous: 3 PM - 11 PM
        assertEquals(8 * 60, billed("16:00-18:00", "18:00-22:00"));
        // 2 h gap is charged: 9-10, 12-13 -> 8:00-14:00
        assertEquals(6 * 60, billed("09:00-10:00", "12:00-13:00"));
        // 10 h gap is not: 10-11 and 20-21 -> 9-11 + 20-22 = 4 h (padding once each end)
        assertEquals(4 * 60, billed("10:00-11:00", "20:00-21:00"));
        // three blocks: middle one gets no padding -> 7-9, 13-14, 19-21 = 5 h
        assertEquals(5 * 60, billed("08:00-09:00", "13:00-14:00", "19:00-20:00"));
    }

    private static boolean onVacademyMeet(String scheduleType, String sessionType, String serverId) {
        LiveClassUsageService.ClassRow r = row("2026-12-04", "16:00", "17:00", "LIVE", "LIVE");
        r.scheduleLinkType = scheduleType;
        r.sessionLinkType = sessionType;
        r.bbbServerId = serverId;
        return LiveClassUsageService.isVacademyMeet(r);
    }

    @Test
    void onlyVacademyMeetClassesCount() {
        assertTrue(onVacademyMeet("bbb", "bbb", null));
        assertTrue(onVacademyMeet("bbb", "other", "pool-1"));
        assertTrue(onVacademyMeet("UNKNOWN", "bbb", null));
        assertTrue(onVacademyMeet(null, "bbb", null));
        for (String other : new String[]{"google meet", "GMEET", "zoom", "ZOOM", "youtube", "ZOHO_MEETING", "CUSTOM"}) {
            assertFalse(onVacademyMeet(other, other, null), other);
            // the class's own type wins over the session's
            assertFalse(onVacademyMeet(other, "bbb", null), other);
        }
        assertFalse(onVacademyMeet("UNKNOWN", "google meet", null));
        assertFalse(onVacademyMeet(null, null, null));
        // uploaded recording vs. a class that ran live and was switched to its recording
        assertFalse(onVacademyMeet("RECORDED", "other", null));
        assertTrue(onVacademyMeet("RECORDED", "bbb", "pool-1"));
    }
}

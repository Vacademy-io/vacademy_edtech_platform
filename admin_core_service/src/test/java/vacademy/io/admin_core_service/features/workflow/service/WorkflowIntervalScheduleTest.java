package vacademy.io.admin_core_service.features.workflow.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.workflow.entity.WorkflowSchedule;

import java.time.Instant;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * "Every N days" schedules (type INTERVAL): the payment reports use them for 15 / 30 / 40-day
 * rhythms, which a cron cannot express. They must step N whole days from the slot that was due,
 * keep their local hour across daylight saving, and leave every cron schedule exactly as it was.
 */
class WorkflowIntervalScheduleTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private static WorkflowSchedule schedule(String type, Integer minutes, String cron, Instant nextRun, String tz) {
        WorkflowSchedule s = new WorkflowSchedule();
        s.setScheduleType(type);
        s.setIntervalMinutes(minutes);
        s.setCronExpression(cron);
        s.setNextRunAt(nextRun);
        s.setTimezone(tz);
        return s;
    }

    @Test
    void stepsNWholeDaysFromTheDueSlotAtTheSameLocalHour() {
        Instant due = Instant.parse("2026-12-10T03:30:00Z"); // 09:00 IST
        Instant next = WorkflowScheduleService.nextIntervalRun(due, 15, IST, Instant.parse("2026-12-10T03:31:00Z"));
        assertEquals(Instant.parse("2026-12-25T03:30:00Z"), next);
    }

    @Test
    void aLongOutageSkipsMissedSlotsInsteadOfBurstingThem() {
        Instant due = Instant.parse("2026-12-10T03:30:00Z");
        // Slots on the grid: 25 Dec, 9 Jan, 24 Jan. "Now" is 20 Jan: the next one is 24 Jan.
        Instant next = WorkflowScheduleService.nextIntervalRun(due, 15, IST, Instant.parse("2027-01-20T00:00:00Z"));
        assertEquals(Instant.parse("2027-01-24T03:30:00Z"), next);
    }

    @Test
    void keepsTheLocalHourAcrossDaylightSaving() {
        ZoneId ny = ZoneId.of("America/New_York");
        Instant due = Instant.parse("2027-03-01T14:00:00Z"); // 09:00 EST
        Instant next = WorkflowScheduleService.nextIntervalRun(due, 15, ny, Instant.parse("2027-03-01T14:01:00Z"));
        assertEquals(Instant.parse("2027-03-16T13:00:00Z"), next); // 09:00 EDT
    }

    @Test
    void onlyWholeDayIntervalsCount() {
        assertTrue(WorkflowScheduleService.isDayInterval(schedule("INTERVAL", 15 * 1440, "0 0 9 * * ?", null, "UTC")));
        assertTrue(WorkflowScheduleService.isDayInterval(schedule("interval", 1440, null, null, "UTC")));
        assertFalse(WorkflowScheduleService.isDayInterval(schedule("INTERVAL", 90, null, null, "UTC")));
        assertFalse(WorkflowScheduleService.isDayInterval(schedule("INTERVAL", 2000, null, null, "UTC")));
        assertFalse(WorkflowScheduleService.isDayInterval(schedule("CRON", 15 * 1440, "0 0 9 * * ?", null, "UTC")));
        assertFalse(WorkflowScheduleService.isDayInterval(schedule("INTERVAL", null, null, null, "UTC")));
    }

    @Test
    void theDispatcherStepsIntervalsAndLeavesCronAlone() {
        WorkflowScheduleService svc = new WorkflowScheduleService(null, null);
        Instant now = Instant.parse("2026-12-10T03:31:00Z");

        WorkflowSchedule every15 = schedule("INTERVAL", 15 * 1440, "0 0 9 * * ?",
                Instant.parse("2026-12-10T03:30:00Z"), "Asia/Kolkata");
        assertEquals(Instant.parse("2026-12-25T03:30:00Z"), svc.calculateNextRunForSchedule(every15, now));

        // A cron schedule goes through the cron path exactly as before: a real future slot, never
        // the "now + 60s" fallback.
        WorkflowSchedule monthly = schedule("CRON", null, "0 0 9 15 * ?", null, "Asia/Kolkata");
        Instant at = svc.calculateNextRunForSchedule(monthly, Instant.now());
        assertTrue(at.isAfter(Instant.now().plusSeconds(600)));
    }

    @Test
    void theFirstRunOfAnIntervalScheduleIsTheNextOccurrenceOfItsHour() {
        // persistSchedule seeds next_run_at from the cron on the row (daily at the chosen hour).
        WorkflowScheduleService svc = new WorkflowScheduleService(null, null);
        Instant first = svc.calculateNextRunTime("0 0 9 * * ?", "Asia/Dubai");
        java.time.ZonedDateTime local = first.atZone(ZoneId.of("Asia/Dubai"));
        assertEquals(9, local.getHour());
        assertEquals(0, local.getMinute());
        assertTrue(first.isAfter(Instant.now()));
        assertTrue(first.isBefore(Instant.now().plusSeconds(24 * 3600 + 60)));
    }
}

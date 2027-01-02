package vacademy.io.admin_core_service.features.syllabus.planner;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.syllabus.planner.BatchPlanner.*;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class BatchPlannerTest {

    private static final LocalDate JAN_1 = LocalDate.of(2026, 1, 1);

    /** Nrithya's shape: 4 trimesters × 3 months × 2 blocks of 2 weeks = 48 weeks, 2 portions per block. */
    private static List<Leaf> nrithyaLeaves() {
        List<Leaf> leaves = new ArrayList<>();
        for (int t = 1; t <= 4; t++) {
            for (int m = 1; m <= 3; m++) {
                for (int b = 1; b <= 2; b++) {
                    String id = "T" + t + "M" + m + "B" + b;
                    leaves.add(new Leaf(id, 2, List.of(id + "-p1", id + "-p2"), List.of("T" + t, "T" + t + "M" + m)));
                }
            }
        }
        return leaves;
    }

    private static Input weeks(List<Leaf> leaves, Set<LocalDate> off, Set<DayOfWeek> classDays, Map<String, LocalDate> pins,
                               LocalDate end) {
        return new Input(Pacing.WEEKS, JAN_1, end, leaves, off, classDays, List.of(), pins);
    }

    @Test
    void nrithyaExampleFromTheSpec() {
        Result r = BatchPlanner.plan(weeks(nrithyaLeaves(), Set.of(), Set.of(), Map.of(), null));
        assertEquals(new Span(JAN_1, LocalDate.of(2026, 3, 25), 1, 12), r.units().get("T1"));
        Span t4 = r.units().get("T4");
        assertEquals(LocalDate.of(2026, 9, 10), t4.start());
        assertEquals(LocalDate.of(2026, 12, 2), t4.end());
        assertEquals(37, t4.first());
        assertEquals(48, t4.last());
        assertEquals(LocalDate.of(2026, 12, 2), r.lastDate());
        // Portion 1 of 2 in a 2-week block is due at the end of its first week, portion 2 at the end of the second.
        assertEquals(LocalDate.of(2026, 1, 7), r.portionDue().get("T1M1B1-p1"));
        assertEquals(LocalDate.of(2026, 1, 14), r.portionDue().get("T1M1B1-p2"));
        assertEquals(0, r.missingClasses());
    }

    @Test
    void spareWeeksBeforeTheEndDate() {
        Result r = BatchPlanner.plan(weeks(nrithyaLeaves(), Set.of(), Set.of(), Map.of(), LocalDate.of(2026, 12, 30)));
        assertFalse(r.pastEnd());
        assertEquals(4, r.spareWeeks()); // weeks starting 3, 10, 17, 24 Dec end by 30 Dec
    }

    @Test
    void endDateBeforeTheLastWeekWarns() {
        Result r = BatchPlanner.plan(weeks(nrithyaLeaves(), Set.of(), Set.of(), Map.of(), LocalDate.of(2026, 11, 30)));
        assertTrue(r.pastEnd());
        assertEquals(0, r.spareWeeks());
    }

    @Test
    void aWeekIsSkippedOnlyWhenEveryClassDayIsOff() {
        Set<DayOfWeek> tueThu = Set.of(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY);
        // Week 2 runs Thu 8 Jan to Wed 14 Jan: class days Thu 8 and Tue 13.
        Set<LocalDate> bothOff = Set.of(LocalDate.of(2026, 1, 8), LocalDate.of(2026, 1, 13));
        Set<LocalDate> oneOff = Set.of(LocalDate.of(2026, 1, 8));

        Result skipped = BatchPlanner.plan(weeks(nrithyaLeaves(), bothOff, tueThu, Map.of(), null));
        assertEquals(LocalDate.of(2026, 1, 21), skipped.portionDue().get("T1M1B1-p2"));
        assertEquals(LocalDate.of(2026, 12, 9), skipped.lastDate());

        Result kept = BatchPlanner.plan(weeks(nrithyaLeaves(), oneOff, tueThu, Map.of(), null));
        assertEquals(LocalDate.of(2026, 1, 14), kept.portionDue().get("T1M1B1-p2"));
        assertEquals(LocalDate.of(2026, 12, 2), kept.lastDate());
    }

    @Test
    void aPinnedUnitStartsAtItsPinAndLaterUnitsFlow() {
        // Pin Trimester 2 to 15 Apr: the week containing 15 Apr starts Thu 9 Apr (week 15).
        Result r = BatchPlanner.plan(weeks(nrithyaLeaves(), Set.of(), Set.of(), Map.of("T2", LocalDate.of(2026, 4, 15)), null));
        assertEquals(LocalDate.of(2026, 4, 9), r.units().get("T2").start());
        assertEquals(15, r.units().get("T2").first());
        assertEquals(LocalDate.of(2026, 12, 16), r.lastDate()); // 2 weeks later than without the pin
        // A pin earlier than where the plan already is does not pull the plan back.
        Result early = BatchPlanner.plan(weeks(nrithyaLeaves(), Set.of(), Set.of(), Map.of("T2", JAN_1), null));
        assertEquals(LocalDate.of(2026, 3, 26), early.units().get("T2").start());
    }

    @Test
    void classPacingUsesScheduledClassesAndSaysHowManyAreMissing() {
        List<LocalDate> classes = new ArrayList<>();
        for (int i = 0; i < 10; i++) classes.add(JAN_1.plusDays(i * 2L)); // 1, 3, 5 … 19 Jan
        List<Leaf> leaves = List.of(
                new Leaf("kinematics", 6, List.of("k1", "k2", "k3"), List.of("mechanics")),
                new Leaf("laws", 6, List.of("l1", "l2"), List.of("mechanics")));
        Set<LocalDate> off = Set.of(LocalDate.of(2026, 1, 5)); // a holiday on the 3rd class
        Result r = BatchPlanner.plan(new Input(Pacing.CLASSES, JAN_1, null, leaves, off, Set.of(), classes, Map.of()));

        // 9 usable classes: 1, 3, 7, 9, 11, 13, 15, 17, 19 Jan.
        assertEquals(new Span(JAN_1, LocalDate.of(2026, 1, 13), 1, 6), r.units().get("kinematics"));
        assertEquals(LocalDate.of(2026, 1, 3), r.portionDue().get("k1"));  // class 2
        assertEquals(LocalDate.of(2026, 1, 9), r.portionDue().get("k2"));  // class 4
        assertEquals(LocalDate.of(2026, 1, 13), r.portionDue().get("k3")); // class 6
        assertEquals(new Span(LocalDate.of(2026, 1, 15), LocalDate.of(2026, 1, 19), 7, 9), r.units().get("laws"));
        assertEquals(LocalDate.of(2026, 1, 19), r.portionDue().get("l1"));  // class 9
        assertNull(r.portionDue().get("l2"));                               // class 12 is not scheduled
        assertEquals(3, r.missingClasses());
        assertEquals(new Span(JAN_1, LocalDate.of(2026, 1, 19), 1, 9), r.units().get("mechanics"));
    }

    @Test
    void allDaysOffDoesNotLoopForever() {
        Set<LocalDate> off = new HashSet<>();
        for (int i = 0; i < 7; i++) off.add(JAN_1.plusDays(i));
        Result r = BatchPlanner.plan(weeks(nrithyaLeaves(), off, Set.of(), Map.of(), null));
        assertEquals(LocalDate.of(2026, 1, 8), r.units().get("T1").start());

        Set<DayOfWeek> noneLeft = EnumSet.of(DayOfWeek.MONDAY);
        Set<LocalDate> everyMonday = new HashSet<>();
        for (int i = 0; i < BatchPlanner.MAX_WEEKS + 5; i++) everyMonday.add(LocalDate.of(2026, 1, 5).plusWeeks(i));
        Result never = BatchPlanner.plan(weeks(nrithyaLeaves(), everyMonday, noneLeft, Map.of(), null));
        assertNull(never.units().get("T1").start());
    }

    @Test
    void teachingWeekOfADate() {
        Input in = weeks(nrithyaLeaves(), Set.of(), Set.of(), Map.of(), null);
        assertEquals(1, BatchPlanner.teachingWeekOf(in, JAN_1));
        assertEquals(12, BatchPlanner.teachingWeekOf(in, LocalDate.of(2026, 3, 25)));
        assertEquals(13, BatchPlanner.teachingWeekOf(in, LocalDate.of(2026, 3, 26)));
        assertNull(BatchPlanner.teachingWeekOf(in, LocalDate.of(2025, 12, 31)));
    }
}

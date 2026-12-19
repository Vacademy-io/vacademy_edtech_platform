package vacademy.io.admin_core_service.features.syllabus.planner;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.syllabus.planner.Coverage.*;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CoverageTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 3, 1);

    /** p1, p2 due in January (week 1–2), p3 due next week, p4 due in April. */
    private static List<Portion> portions() {
        return List.of(new Portion("p1", LocalDate.of(2026, 1, 7), 1), new Portion("p2", LocalDate.of(2026, 1, 14), 2),
                new Portion("p3", LocalDate.of(2026, 3, 7), 10), new Portion("p4", LocalDate.of(2026, 4, 30), 17));
    }

    private static Input input(Mode mode, Map<String, Taught> taught, Map<String, Set<String>> present,
                               Map<String, Map<String, Boolean>> marks, Student... students) {
        return new Input(mode, TODAY, 9, portions(), taught, present, marks, List.of(students));
    }

    @Test
    void attendedClassesCoverWhatWasTaughtThere() {
        Map<String, Taught> taught = Map.of("p1", new Taught("c1", LocalDate.of(2026, 1, 5)),
                "p2", new Taught("c2", LocalDate.of(2026, 1, 12)));
        Map<String, Set<String>> present = Map.of("c1", Set.of("asha", "ravi"), "c2", Set.of("asha"));
        Map<String, StudentResult> r = Coverage.compute(input(Mode.FROM_ATTENDANCE, taught, present, Map.of(),
                new Student("asha", null), new Student("ravi", null)));
        assertEquals("ON_TRACK", r.get("asha").state());
        assertEquals("BEHIND", r.get("ravi").state());
        assertEquals(List.of("p2"), r.get("ravi").catchUp());
        assertEquals(1, r.get("ravi").behind());
        assertEquals(8, r.get("ravi").behindSlots()); // week 9 now, oldest missing week 2
    }

    @Test
    void marksOverrideAttendanceBothWays() {
        Map<String, Taught> taught = Map.of("p1", new Taught("c1", LocalDate.of(2026, 1, 5)),
                "p2", new Taught("c1", LocalDate.of(2026, 1, 5)));
        Map<String, Set<String>> present = Map.of("c1", Set.of("asha"));
        Map<String, Map<String, Boolean>> marks = Map.of("asha", Map.of("p2", false), "ravi", Map.of("p1", true, "p2", true));
        Map<String, StudentResult> r = Coverage.compute(input(Mode.FROM_ATTENDANCE, taught, present, marks,
                new Student("asha", null), new Student("ravi", null)));
        assertEquals(List.of("p2"), r.get("asha").catchUp());
        assertEquals("ON_TRACK", r.get("ravi").state());
    }

    @Test
    void taughtWithoutAClassCountsForStudentsAlreadyInTheBatch() {
        Map<String, Taught> taught = Map.of("p1", new Taught(null, LocalDate.of(2026, 1, 5)),
                "p2", new Taught(null, LocalDate.of(2026, 1, 12)));
        Map<String, StudentResult> r = Coverage.compute(input(Mode.FROM_ATTENDANCE, taught, Map.of(), Map.of(),
                new Student("early", LocalDate.of(2025, 12, 20)), new Student("late", LocalDate.of(2026, 1, 10))));
        assertEquals("ON_TRACK", r.get("early").state());
        assertEquals(List.of("p1"), r.get("late").catchUp());
    }

    @Test
    void teacherMarksModeCountsOnlyDoneMarks() {
        Map<String, Taught> taught = Map.of("p1", new Taught("c1", LocalDate.of(2026, 1, 5)));
        Map<String, Set<String>> present = Map.of("c1", Set.of("asha"));
        Map<String, Map<String, Boolean>> marks = Map.of("asha", Map.of("p2", true, "p3", true));
        StudentResult asha = Coverage.compute(input(Mode.TEACHER_MARKS, taught, present, marks,
                new Student("asha", null))).get("asha");
        assertEquals(List.of("p1"), asha.catchUp());
        assertEquals(1, asha.ahead()); // p3 is not due yet but covered
        assertEquals(2, asha.covered());
    }

    @Test
    void aheadWhenOnTrackAndSomethingLaterIsCovered() {
        Map<String, Map<String, Boolean>> marks = Map.of("asha", Map.of("p1", true, "p2", true, "p4", true));
        StudentResult asha = Coverage.compute(input(Mode.TEACHER_MARKS, Map.of(), Map.of(), marks,
                new Student("asha", null))).get("asha");
        assertEquals("AHEAD", asha.state());
        assertEquals(0, asha.behindSlots());
    }

    @Test
    void portionsDueTodayAreNotYetBehind() {
        List<Portion> ps = List.of(new Portion("p1", TODAY, 9));
        StudentResult r = Coverage.one(new Input(Mode.TEACHER_MARKS, TODAY, 9, ps, Map.of(), Map.of(), Map.of(),
                List.of()), new Student("asha", null));
        assertEquals("ON_TRACK", r.state());
    }
}

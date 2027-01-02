package vacademy.io.admin_core_service.features.syllabus.planner;

import java.time.LocalDate;
import java.util.*;

/**
 * Which portions each student covered, and their status against the batch plan. Pure: no database.
 *
 * <p>FROM_ATTENDANCE: a student covered a portion when it was taught in a class they attended
 * (attendance PRESENT), or, when it was taught without a class (offline, imported), when they were
 * already in the batch that day. A staff mark overrides either way (DONE or NOT_DONE).
 * <p>TEACHER_MARKS: only a DONE mark counts.
 * <p>Status compares coverage with the plan's due dates, never with what the batch was taught:
 * Behind when any portion due before today is not covered; Ahead when on track and something not
 * yet due is covered; otherwise On Track.
 */
public final class Coverage {

    private Coverage() {}

    public enum Mode { FROM_ATTENDANCE, TEACHER_MARKS }

    /** A portion of the syllabus in plan order, with its due date and slot (null when unplanned). */
    public record Portion(String id, LocalDate due, Integer slot) {}

    /** What the batch was taught: in a class (scheduleId) or without one. */
    public record Taught(String scheduleId, LocalDate taughtOn) {}

    public record Student(String userId, LocalDate joinedOn) {}

    public record Input(Mode mode, LocalDate today, int currentSlot, List<Portion> portions,
                        Map<String, Taught> taught, Map<String, Set<String>> presentBySchedule,
                        Map<String, Map<String, Boolean>> marks, List<Student> students) {}

    /** One student's result. catchUp: due portions not covered, in plan order (oldest first). */
    public record StudentResult(String userId, String state, int behind, int behindSlots, int ahead, int covered,
                                Set<String> coveredIds, List<String> catchUp) {}

    public static Map<String, StudentResult> compute(Input in) {
        Map<String, StudentResult> out = new LinkedHashMap<>();
        for (Student s : in.students()) out.put(s.userId(), one(in, s));
        return out;
    }

    public static StudentResult one(Input in, Student s) {
        Map<String, Boolean> marks = in.marks().getOrDefault(s.userId(), Map.of());
        Set<String> covered = new LinkedHashSet<>();
        List<String> catchUp = new ArrayList<>();
        int ahead = 0;
        Integer oldestMissing = null;
        for (Portion p : in.portions()) {
            boolean has = covers(in, s, p.id(), marks);
            if (has) covered.add(p.id());
            boolean due = p.due() != null && p.due().isBefore(in.today());
            if (due && !has) {
                catchUp.add(p.id());
                if (p.slot() != null && (oldestMissing == null || p.slot() < oldestMissing)) oldestMissing = p.slot();
            } else if (!due && has) {
                ahead++;
            }
        }
        String state = !catchUp.isEmpty() ? "BEHIND" : ahead > 0 ? "AHEAD" : "ON_TRACK";
        int behindSlots = oldestMissing == null ? 0 : Math.max(1, in.currentSlot() - oldestMissing + 1);
        return new StudentResult(s.userId(), state, catchUp.size(), behindSlots, ahead, covered.size(), covered, catchUp);
    }

    static boolean covers(Input in, Student s, String portionId, Map<String, Boolean> marks) {
        Boolean mark = marks.get(portionId);
        if (mark != null) return mark;
        if (in.mode() == Mode.TEACHER_MARKS) return false;
        Taught t = in.taught().get(portionId);
        if (t == null) return false;
        if (t.scheduleId() != null) {
            return in.presentBySchedule().getOrDefault(t.scheduleId(), Set.of()).contains(s.userId());
        }
        return s.joinedOn() == null || !s.joinedOn().isAfter(t.taughtOn());
    }
}

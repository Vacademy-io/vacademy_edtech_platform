package vacademy.io.admin_core_service.features.class_timetable.planner;

import vacademy.io.admin_core_service.features.class_timetable.planner.PlannerDtos.*;
import vacademy.io.admin_core_service.features.class_timetable.planner.domain.*;

import java.util.*;
import java.util.stream.Collectors;

/** Turns staff input into the solver's week, and the solved week back into placements. */
final class PlanBuilder {

    private PlanBuilder() {
    }

    /** Named teachers if the need names any (and they exist), else everyone who teaches the subject. */
    static List<String> allowedTeacherIds(SubjectNeed need, List<TeacherInput> teachers) {
        Set<String> known = teachers.stream().map(TeacherInput::userId).collect(Collectors.toSet());
        if (need.teacherIds() != null && !need.teacherIds().isEmpty()) {
            return need.teacherIds().stream().filter(known::contains).distinct().toList();
        }
        return teachers.stream()
                .filter(t -> t.subjects() != null
                        && t.subjects().stream().anyMatch(s -> s.trim().equalsIgnoreCase(need.subject().trim())))
                .map(TeacherInput::userId).toList();
    }

    record Built(Plan plan, List<Lesson> noTeacher, List<Placement> unusableLocks) {
    }

    static Built build(PlanInput in) {
        List<PlanSlot> slots = new ArrayList<>();
        for (int d = 0; d < in.days().size(); d++) {
            for (int p = 0; p < in.periods().size(); p++) {
                slots.add(new PlanSlot(d, p));
            }
        }
        Map<String, PlanTeacher> teachers = new LinkedHashMap<>();
        for (TeacherInput t : in.teachers()) {
            Set<PlanSlot> off = t.unavailable() == null ? Set.of() : t.unavailable().stream()
                    .map(s -> new PlanSlot(s.day(), s.period())).collect(Collectors.toUnmodifiableSet());
            Set<String> subjects = t.subjects() == null ? Set.of() : Set.copyOf(t.subjects());
            teachers.put(t.userId(), new PlanTeacher(t.userId(), t.name(), subjects, orZero(t.maxPerWeek()),
                    orZero(t.maxPerDay()), off));
        }
        Map<String, PlanRoom> rooms = new LinkedHashMap<>();
        if (in.rooms() != null) {
            in.rooms().forEach(r -> rooms.put(r.roomId(),
                    new PlanRoom(r.roomId(), r.name(), orZero(r.capacity()), blankToNull(r.branch()))));
        }

        List<Lesson> lessons = new ArrayList<>();
        List<Lesson> noTeacher = new ArrayList<>();
        int n = 0;
        for (BatchInput b : in.batches()) {
            PlanBatch batch = new PlanBatch(b.batchId(), b.name(), orZero(b.size()), blankToNull(b.branch()));
            for (SubjectNeed need : b.needs()) {
                List<PlanTeacher> able = allowedTeacherIds(need, in.teachers()).stream().map(teachers::get).toList();
                for (int i = 0; i < need.perWeek(); i++) {
                    Lesson lesson = new Lesson(String.format("L%05d", n++), batch, need.subject().trim(), able);
                    (able.isEmpty() ? noTeacher : lessons).add(lesson);
                }
            }
        }

        List<Placement> unusable = new ArrayList<>();
        Set<Lesson> taken = new HashSet<>();
        for (Placement lock : in.locks() == null ? List.<Placement>of() : in.locks()) {
            PlanTeacher teacher = teachers.get(lock.teacherId());
            PlanRoom room = lock.roomId() == null ? null : rooms.get(lock.roomId());
            boolean inWeek = lock.day() >= 0 && lock.day() < in.days().size()
                    && lock.period() >= 0 && lock.period() < in.periods().size();
            Optional<Lesson> free = lessons.stream()
                    .filter(l -> !taken.contains(l) && l.getBatch().id().equals(lock.batchId())
                            && l.getSubject().equalsIgnoreCase(lock.subject())
                            && l.getAllowedTeachers().contains(teacher))
                    .findFirst();
            boolean roomOk = lock.roomId() == null
                    || (room != null && free.isPresent() && room.serves(free.get().getBatch().branch()));
            if (teacher == null || !inWeek || free.isEmpty() || !roomOk) {
                unusable.add(lock);
                continue;
            }
            free.get().lock(new PlanSlot(lock.day(), lock.period()), teacher, room);
            taken.add(free.get());
        }

        Plan plan = new Plan(slots, new ArrayList<>(teachers.values()), new ArrayList<>(rooms.values()),
                new PlanSettings(!rooms.isEmpty()), lessons);
        return new Built(plan, noTeacher, unusable);
    }

    static List<Placement> placements(Plan solved) {
        return solved.getLessons().stream()
                .filter(l -> l.getSlot() != null)
                .sorted(Comparator.comparing((Lesson l) -> l.getBatch().id()).thenComparing(Lesson::day)
                        .thenComparing(Lesson::period))
                .map(l -> new Placement(l.getBatch().id(), l.getSubject(), l.getTeacher().id(),
                        l.getRoom() == null ? null : l.getRoom().id(), l.day(), l.period(), l.isLocked()))
                .toList();
    }

    static List<LeftOut> leftOut(Plan solved, List<Lesson> noTeacher) {
        Map<List<String>, Integer> counts = new LinkedHashMap<>();
        solved.getLessons().stream().filter(l -> l.getSlot() == null)
                .forEach(l -> counts.merge(List.of(l.getBatch().id(), l.getSubject()), 1, Integer::sum));
        noTeacher.forEach(l -> counts.merge(List.of(l.getBatch().id(), l.getSubject()), 1, Integer::sum));
        return counts.entrySet().stream()
                .map(e -> new LeftOut(e.getKey().get(0), e.getKey().get(1), e.getValue())).toList();
    }

    static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static int orZero(Integer v) {
        return v == null ? 0 : v;
    }
}

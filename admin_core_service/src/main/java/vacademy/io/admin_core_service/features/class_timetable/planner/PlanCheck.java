package vacademy.io.admin_core_service.features.class_timetable.planner;

import vacademy.io.admin_core_service.features.class_timetable.planner.PlannerDtos.*;

import java.util.*;

/**
 * "Can it be done?" before any timetable: periods needed against periods available, by subject, by batch and in
 * total. Every number is an upper bound on what is possible, so a problem here means the week cannot fit as asked;
 * no problem here does not promise it will.
 */
public final class PlanCheck {

    private PlanCheck() {
    }

    public static CheckResult check(PlanInput in) {
        int week = in.days().size() * in.periods().size();
        List<Problem> problems = new ArrayList<>();

        Map<String, TeacherInput> teachers = new LinkedHashMap<>();
        in.teachers().forEach(t -> teachers.put(t.userId(), t));

        Map<String, Integer> neededBySubject = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Map<String, Set<String>> teachersBySubject = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Map<String, Integer> onlyTeacherNeed = new HashMap<>();
        List<BatchLoad> batchLoads = new ArrayList<>();
        int totalNeeded = 0;

        for (BatchInput b : in.batches()) {
            int batchNeed = 0;
            for (SubjectNeed n : b.needs()) {
                if (n.perWeek() <= 0) {
                    continue;
                }
                batchNeed += n.perWeek();
                neededBySubject.merge(n.subject(), n.perWeek(), Integer::sum);
                List<String> able = PlanBuilder.allowedTeacherIds(n, in.teachers());
                if (able.isEmpty()) {
                    problems.add(new Problem(ProblemKind.NO_TEACHER, n.subject(), b.batchId(), null,
                            n.perWeek(), 0));
                }
                teachersBySubject.computeIfAbsent(n.subject(), k -> new LinkedHashSet<>()).addAll(able);
                if (able.size() == 1) {
                    onlyTeacherNeed.merge(able.get(0), n.perWeek(), Integer::sum);
                }
            }
            totalNeeded += batchNeed;
            batchLoads.add(new BatchLoad(b.batchId(), b.name(), batchNeed, week));
            if (batchNeed > week) {
                problems.add(new Problem(ProblemKind.BATCH_OVERFULL, null, b.batchId(), null, batchNeed, week));
            }
        }

        List<SubjectLoad> subjectLoads = new ArrayList<>();
        neededBySubject.forEach((subject, needed) -> {
            Set<String> ids = teachersBySubject.getOrDefault(subject, Set.of());
            int available = ids.stream().mapToInt(id -> capacity(teachers.get(id), in)).sum();
            subjectLoads.add(new SubjectLoad(subject, needed, available, ids.size()));
            if (!ids.isEmpty() && needed > available) {
                problems.add(new Problem(ProblemKind.SUBJECT_SHORT, subject, null, null, needed, available));
            }
        });

        Set<String> used = new HashSet<>();
        teachersBySubject.values().forEach(used::addAll);
        int teacherTotal = used.stream().mapToInt(id -> capacity(teachers.get(id), in)).sum();
        if (totalNeeded > teacherTotal && !used.isEmpty()) {
            problems.add(new Problem(ProblemKind.TEACHERS_SHORT, null, null, null, totalNeeded, teacherTotal));
        }
        onlyTeacherNeed.forEach((id, needed) -> {
            int cap = capacity(teachers.get(id), in);
            if (needed > cap) {
                problems.add(new Problem(ProblemKind.TEACHER_OVERBOOKED, null, null, id, needed, cap));
            }
        });

        List<RoomInput> rooms = in.rooms() == null ? List.of() : in.rooms();
        if (!rooms.isEmpty()) {
            if (totalNeeded > rooms.size() * week) {
                problems.add(new Problem(ProblemKind.ROOMS_SHORT, null, null, null, totalNeeded,
                        rooms.size() * week));
            }
            boolean anyUnknown = rooms.stream().anyMatch(r -> r.capacity() == null || r.capacity() <= 0);
            int biggest = rooms.stream().mapToInt(r -> r.capacity() == null ? 0 : r.capacity()).max().orElse(0);
            for (BatchInput b : in.batches()) {
                if (!anyUnknown && b.size() != null && b.size() > biggest) {
                    problems.add(new Problem(ProblemKind.NO_ROOM_BIG_ENOUGH, null, b.batchId(), null, b.size(),
                            biggest));
                }
            }
        }
        return new CheckResult(problems.isEmpty(), problems, subjectLoads, batchLoads);
    }

    /** Periods a teacher can give in the week: free periods, capped by the weekly and daily limits. */
    static int capacity(TeacherInput t, PlanInput in) {
        if (t == null) {
            return 0;
        }
        int days = in.days().size();
        int periods = in.periods().size();
        Set<SlotRef> off = t.unavailable() == null ? Set.of() : new HashSet<>(t.unavailable());
        int free = 0;
        for (int d = 0; d < days; d++) {
            int freeToday = 0;
            for (int p = 0; p < periods; p++) {
                if (!off.contains(new SlotRef(d, p))) {
                    freeToday++;
                }
            }
            free += t.maxPerDay() != null && t.maxPerDay() > 0 ? Math.min(freeToday, t.maxPerDay()) : freeToday;
        }
        return t.maxPerWeek() != null && t.maxPerWeek() > 0 ? Math.min(free, t.maxPerWeek()) : free;
    }
}

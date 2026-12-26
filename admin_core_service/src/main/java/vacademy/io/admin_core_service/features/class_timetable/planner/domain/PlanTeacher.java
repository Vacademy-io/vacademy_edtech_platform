package vacademy.io.admin_core_service.features.class_timetable.planner.domain;

import ai.timefold.solver.core.api.domain.lookup.PlanningId;

import java.util.Set;

/**
 * A teacher the planner may use. {@code maxPerWeek} and {@code maxPerDay} count periods; 0 means no limit.
 * {@code unavailable} are the periods the teacher cannot take.
 */
public record PlanTeacher(@PlanningId String id, String name, Set<String> subjects, int maxPerWeek, int maxPerDay,
                          Set<PlanSlot> unavailable) {

    public boolean teaches(String subject) {
        return subjects.stream().anyMatch(s -> s.equalsIgnoreCase(subject));
    }
}

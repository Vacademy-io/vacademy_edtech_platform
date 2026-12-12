package vacademy.io.admin_core_service.features.class_timetable.planner.domain;

import ai.timefold.solver.core.api.domain.lookup.PlanningId;

/** A room; {@code capacity} 0 means unknown, which fits any batch. */
public record PlanRoom(@PlanningId String id, String name, int capacity) {
}

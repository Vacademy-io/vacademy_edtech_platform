package vacademy.io.admin_core_service.features.class_timetable.planner.domain;

/** One period on one working day of the week: {@code day} and {@code period} index the plan's lists. */
public record PlanSlot(int day, int period) {
}

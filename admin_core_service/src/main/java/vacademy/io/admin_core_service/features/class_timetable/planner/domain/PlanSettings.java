package vacademy.io.admin_core_service.features.class_timetable.planner.domain;

/** Plan-wide facts the rules read: whether rooms are being planned at all. */
public record PlanSettings(boolean roomsPlanned) {
}

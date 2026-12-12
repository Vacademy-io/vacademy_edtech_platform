package vacademy.io.admin_core_service.features.class_timetable.planner.domain;

/** A batch; {@code size} 0 means unknown. {@code branch} is used to keep a teacher at one branch a day. */
public record PlanBatch(String id, String name, int size, String branch) {
}

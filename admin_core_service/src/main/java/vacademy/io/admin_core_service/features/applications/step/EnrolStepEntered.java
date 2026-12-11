package vacademy.io.admin_core_service.features.applications.step;

/** Somebody reached an enrol step; they are enrolled once that is committed, if it is clear where. */
public record EnrolStepEntered(String stepInstanceId) {
}

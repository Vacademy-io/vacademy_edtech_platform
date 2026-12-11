package vacademy.io.admin_core_service.features.applications.service;

/** A new application was made; the applicant may need a login. */
public record ApplicationOpened(String instituteId, String intakeId, String userId) {
}

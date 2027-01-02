package vacademy.io.admin_core_service.features.syllabus.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/**
 * The institute switch and the access rules every syllabus endpoint goes through.
 *
 * <p>Setting {@code SYLLABUS_TRACKING_SETTING} (per institute, off when absent):
 * {@code {"enabled": false, "show_covered_to_students": false, "default_coverage_mode": "FROM_ATTENDANCE",
 * "admin_alert_after_days": 14, "lesson_notes": false, "lesson_note_approval": true,
 * "show_covered_to_parents": false}}.
 *
 * <p>Staff only, never the root flag (learners carry it). Admins (ADMIN authority or platform super
 * admin) see every batch; when "Teachers see only their assigned batches" is on, a teacher reads and
 * marks only the batches assigned to them. Syllabus edits are admin-only.
 */
@Service
@RequiredArgsConstructor
public class SyllabusAccess {

    public static final String SETTING_KEY = "SYLLABUS_TRACKING_SETTING";
    public static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final InstituteAccessValidator validator;
    private final TeacherScopeService teacherScopeService;

    public record Settings(boolean enabled, boolean showCoveredToStudents, String defaultCoverageMode,
                           int adminAlertAfterDays, boolean lessonNotes, boolean lessonNoteApproval,
                           boolean showCoveredToParents) {}

    public record Batch(String packageSessionId, String packageId, String levelId, String sessionId, String courseName,
                        String levelName, String batchName) {}

    public static LocalDate today() {
        return LocalDate.now(ZONE);
    }

    public Settings settings(String instituteId) {
        List<String> json = jdbc.queryForList("SELECT setting_json FROM institutes WHERE id = ?", String.class, instituteId);
        JsonNode data = MAPPER.missingNode();
        if (!json.isEmpty() && json.get(0) != null) {
            try {
                data = MAPPER.readTree(json.get(0)).path("setting").path(SETTING_KEY).path("data");
            } catch (Exception ignored) {
                // unreadable settings count as off
            }
        }
        String mode = data.path("default_coverage_mode").asText("FROM_ATTENDANCE");
        return new Settings(data.path("enabled").asBoolean(false), data.path("show_covered_to_students").asBoolean(false),
                "TEACHER_MARKS".equals(mode) ? "TEACHER_MARKS" : "FROM_ATTENDANCE",
                Math.max(1, data.path("admin_alert_after_days").asInt(14)),
                data.path("lesson_notes").asBoolean(false), data.path("lesson_note_approval").asBoolean(true),
                data.path("show_covered_to_parents").asBoolean(false));
    }

    /** Staff of the institute with the feature on. */
    public void requireStaff(CustomUserDetails user, String instituteId) {
        validator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        requireEnabled(instituteId);
    }

    /** Admin of the institute with the feature on (syllabus edits, bulk start dates). */
    public void requireAdmin(CustomUserDetails user, String instituteId) {
        validator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        if (!validator.isInstituteAdminOrSuperAdmin(user)) {
            throw new ForbiddenException("Only an admin can change the syllabus.");
        }
        requireEnabled(instituteId);
    }

    public boolean isAdmin(CustomUserDetails user) {
        return validator.isInstituteAdminOrSuperAdmin(user);
    }

    /** Staff who may see this batch: it belongs to the institute and is in the caller's teacher scope. */
    public Batch requireBatch(CustomUserDetails user, String instituteId, String packageSessionId) {
        requireStaff(user, instituteId);
        Batch batch = batchOf(instituteId, packageSessionId);
        teacherScopeService.requireBatch(teacherScopeService.scopeFor(user, instituteId), packageSessionId);
        return batch;
    }

    private void requireEnabled(String instituteId) {
        if (!settings(instituteId).enabled()) {
            throw new VacademyException("Syllabus tracking is not switched on for this institute");
        }
    }

    /** The batch, only if it belongs to this institute. */
    public Batch batchOf(String instituteId, String packageSessionId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT ps.id, ps.package_id, ps.level_id, ps.session_id, p.package_name, l.level_name, s.session_name
                  FROM package_session ps
                  JOIN package_institute pi ON pi.package_id = ps.package_id AND pi.institute_id = ?
                  JOIN package p ON p.id = ps.package_id
                  LEFT JOIN level l ON l.id = ps.level_id
                  LEFT JOIN session s ON s.id = ps.session_id
                 WHERE ps.id = ?
                 LIMIT 1
                """, instituteId, packageSessionId);
        if (rows.isEmpty()) throw new VacademyException("Batch not found in this institute");
        Map<String, Object> r = rows.get(0);
        return new Batch((String) r.get("id"), (String) r.get("package_id"), (String) r.get("level_id"),
                (String) r.get("session_id"), (String) r.get("package_name"), (String) r.get("level_name"),
                (String) r.get("session_name"));
    }

    /** The course, only if it belongs to this institute. */
    public void requireCourse(String instituteId, String packageId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM package_institute WHERE package_id = ? AND institute_id = ?",
                Integer.class, packageId, instituteId);
        if (n == null || n == 0) throw new VacademyException("Course not found in this institute");
    }
}

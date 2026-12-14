package vacademy.io.admin_core_service.features.syllabus.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusAccess;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;

/**
 * Syllabus tracking, learner side. Returns only facts about the caller's own batches and never a
 * status or a catch-up list (those are staff only).
 */
@RestController
@RequestMapping("/admin-core-service/syllabus/learner/v1")
@RequiredArgsConstructor
public class SyllabusLearnerController {

    private final SyllabusAccess access;
    private final NamedParameterJdbcTemplate jdbc;

    /**
     * Units the batch has completed (every portion taught), for the "When the batch completes a unit"
     * unlock rule. Once completed a unit stays listed. With syllabus tracking off, enabled is false and
     * the rule must not lock anything.
     */
    @GetMapping("/unlocked-units")
    public ResponseEntity<Map<String, Object>> unlockedUnits(@RequestParam("instituteId") String instituteId,
                                                             @RequestParam("packageSessionId") String packageSessionId,
                                                             @RequestAttribute("user") CustomUserDetails user) {
        if (!access.settings(instituteId).enabled()) return ResponseEntity.ok(Map.of("enabled", false, "unit_ids", List.of()));
        Integer member = jdbc.queryForObject("""
                SELECT COUNT(*) FROM student_session_institute_group_mapping
                 WHERE user_id = :u AND package_session_id = :ps AND institute_id = :inst
                """, Map.of("u", user.getUserId(), "ps", packageSessionId, "inst", instituteId), Integer.class);
        if (member == null || member == 0) return ResponseEntity.ok(Map.of("enabled", true, "unit_ids", List.of()));
        List<String> ids = jdbc.queryForList("""
                SELECT unit_id FROM batch_unit_unlock WHERE package_session_id = :ps AND institute_id = :inst
                """, Map.of("ps", packageSessionId, "inst", instituteId), String.class);
        return ResponseEntity.ok(Map.of("enabled", true, "unit_ids", ids));
    }
}

package vacademy.io.admin_core_service.features.syllabus.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.GuardedChild;
import vacademy.io.admin_core_service.core.security.GuardianAccessGuard;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusAccess;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusLearnerService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;
import java.util.Map;

/**
 * Syllabus tracking, learner and parent side. Returns only facts about the caller's own batches (or
 * their linked child's) and never a status or a catch-up list (those are staff only).
 */
@RestController
@RequiredArgsConstructor
public class SyllabusLearnerController {

    private final SyllabusAccess access;
    private final SyllabusLearnerService learnerService;
    private final GuardianAccessGuard guardianGuard;
    private final NamedParameterJdbcTemplate jdbc;

    /**
     * Units the batch has completed (every portion taught), for the "When the batch completes a unit"
     * unlock rule. Once completed a unit stays listed. With syllabus tracking off, enabled is false and
     * the rule must not lock anything.
     */
    @GetMapping("/admin-core-service/syllabus/learner/v1/unlocked-units")
    public ResponseEntity<Map<String, Object>> unlockedUnits(@RequestParam("instituteId") String instituteId,
                                                             @RequestParam("packageSessionId") String packageSessionId,
                                                             @RequestAttribute("user") CustomUserDetails user) {
        if (!access.settings(instituteId).enabled()) return ResponseEntity.ok(Map.of("enabled", false, "unit_ids", List.of()));
        if (!learnerService.isMember(user.getUserId(), instituteId, packageSessionId)) {
            return ResponseEntity.ok(Map.of("enabled", true, "unit_ids", List.of()));
        }
        List<String> ids = jdbc.queryForList("""
                SELECT unit_id FROM batch_unit_unlock WHERE package_session_id = :ps AND institute_id = :inst
                """, Map.of("ps", packageSessionId, "inst", instituteId), String.class);
        return ResponseEntity.ok(Map.of("enabled", true, "unit_ids", ids));
    }

    /**
     * What the caller's batch covered, by date (setting "Show students what was covered"). With the
     * setting off, {@code shown} is false and nothing else is returned.
     */
    @GetMapping("/admin-core-service/syllabus/learner/v1/covered")
    public ResponseEntity<Map<String, Object>> covered(@RequestParam("instituteId") String instituteId,
                                                       @RequestParam("packageSessionId") String packageSessionId,
                                                       @RequestAttribute("user") CustomUserDetails user) {
        SyllabusAccess.Settings st = access.settings(instituteId);
        if (!st.enabled() || !st.showCoveredToStudents()) return ResponseEntity.ok(Map.of("shown", false));
        if (!learnerService.isMember(user.getUserId(), instituteId, packageSessionId)) {
            throw new ForbiddenException("You are not in this batch");
        }
        return ResponseEntity.ok(shown(learnerService.covered(instituteId, packageSessionId)));
    }

    /**
     * Parent view of a linked child's batch (setting "Show parents what was covered"). The institute
     * comes from the clientId header via the guardian guard, as in the rest of the parent portal.
     */
    @GetMapping("/admin-core-service/parent-portal/v1/children/{childUserId}/syllabus-covered")
    public ResponseEntity<Map<String, Object>> childCovered(@PathVariable("childUserId") String childUserId,
                                                            @RequestParam(value = "packageSessionId", required = false) String packageSessionId,
                                                            @RequestAttribute("user") CustomUserDetails user) {
        GuardedChild child = guardianGuard.requireLinkedChild(user, childUserId);
        SyllabusAccess.Settings st = access.settings(child.instituteId());
        if (!st.enabled() || !st.showCoveredToParents()) return ResponseEntity.ok(Map.of("shown", false));
        List<String> batches = child.packageSessionIds() == null ? List.of() : child.packageSessionIds();
        if (packageSessionId != null && !packageSessionId.isBlank()) {
            if (!batches.contains(packageSessionId)) throw new ForbiddenException("Your child is not in this batch");
            batches = List.of(packageSessionId);
        }
        List<Map<String, Object>> out = new java.util.ArrayList<>();
        for (String ps : batches) {
            Map<String, Object> c = learnerService.covered(child.instituteId(), ps);
            if (!Boolean.TRUE.equals(c.get("ready"))) continue;
            Map<String, Object> m = new java.util.LinkedHashMap<>(c);
            m.put("package_session_id", ps);
            out.add(m);
        }
        return ResponseEntity.ok(Map.of("shown", true, "batches", out));
    }

    private static Map<String, Object> shown(Map<String, Object> covered) {
        Map<String, Object> m = new java.util.LinkedHashMap<>(covered);
        m.put("shown", true);
        return m;
    }
}

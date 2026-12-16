package vacademy.io.admin_core_service.features.class_start.controller;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.class_start.service.ClassStartService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * A learner's first class day in a batch. Set by staff only. Setting
 * one needs Settings → Breaks and holds; clearing always works.
 */
@RestController
@RequestMapping("/admin-core-service/v1/class-start")
@RequiredArgsConstructor
public class ClassStartController {

    private final ClassStartService service;
    private final InstituteAccessValidator instituteAccessValidator;

    @GetMapping("/learner/{userId}")
    public ResponseEntity<List<Map<String, Object>>> forLearner(@PathVariable String userId,
                                                                @RequestParam String instituteId,
                                                                @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(service.forLearner(instituteId, userId));
    }

    /** Sets the first class day, or clears it when start_date is empty. */
    @PutMapping("/learner/{userId}")
    @Auditable(entityType = "LEARNER", action = "ACCESS_CHANGE", entityIdExpr = "#userId",
            descriptionExpr = "'set first class day ' + #request?.startDate + ' for learner ' + #userId")
    public ResponseEntity<Map<String, Object>> set(@PathVariable String userId,
                                                   @RequestParam String instituteId,
                                                   @RequestBody SetRequest request,
                                                   @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        if (request == null || request.getPackageSessionId() == null) throw new VacademyException("Choose the batch");
        if (request.getStartDate() == null) {
            service.clear(instituteId, userId, request.getPackageSessionId());
        } else {
            service.set(instituteId, userId, request.getPackageSessionId(), request.getStartDate(),
                    user.getUserId(), user.getFullName());
        }
        return ResponseEntity.ok(Map.of("saved", true));
    }

    @Data
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SetRequest {
        private String packageSessionId;
        private LocalDate startDate;
    }
}

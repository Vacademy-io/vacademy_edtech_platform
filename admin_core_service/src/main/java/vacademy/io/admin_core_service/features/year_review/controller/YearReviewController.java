package vacademy.io.admin_core_service.features.year_review.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable;
import vacademy.io.admin_core_service.features.year_review.dto.InstituteYearReviewDTO;
import vacademy.io.admin_core_service.features.year_review.dto.LearnerStorySettingsRequest;
import vacademy.io.admin_core_service.features.year_review.dto.LearnerYearReviewDTO;
import vacademy.io.admin_core_service.features.year_review.service.YearReviewService;
import vacademy.io.common.auth.model.CustomUserDetails;

/**
 * The year review: the institute's own for its admins, and each learner's own story. The
 * learner is always the caller, never a parameter.
 */
@RestController
@RequestMapping("/admin-core-service/year-review/v1")
@RequiredArgsConstructor
public class YearReviewController {

    private final YearReviewService service;
    private final InstituteAccessValidator access;

    @GetMapping("/institutes/{instituteId}")
    public ResponseEntity<InstituteYearReviewDTO> forAdmins(@PathVariable String instituteId,
                                                            @RequestAttribute("user") CustomUserDetails user) {
        requireWholeInstituteAdmin(user, instituteId);
        return ResponseEntity.ok(service.forAdmins(instituteId));
    }

    @PutMapping("/institutes/{instituteId}/learners")
    @Auditable(
            entityType = "YEAR_REVIEW",
            action = "UPDATE",
            entityIdExpr = "#instituteId",
            descriptionExpr = "#request?.whatChanged()",
            conditionExpr = "#result?.body?.available()")
    public ResponseEntity<InstituteYearReviewDTO> saveLearnerSettings(
            @PathVariable String instituteId,
            @RequestBody LearnerStorySettingsRequest request,
            @RequestAttribute("user") CustomUserDetails user) {
        requireWholeInstituteAdmin(user, instituteId);
        return ResponseEntity.ok(service.saveLearnerSettings(instituteId, request, user.getUserId()));
    }

    @GetMapping("/learner/mine")
    public ResponseEntity<LearnerYearReviewDTO> mine(@RequestParam String instituteId,
                                                     @RequestAttribute("user") CustomUserDetails user) {
        access.requireInstituteMember(user, instituteId);
        return ResponseEntity.ok(service.forLearner(instituteId, user.getUserId()));
    }

    @PostMapping("/learner/mine/opened")
    public ResponseEntity<Void> opened(@RequestParam String instituteId,
                                       @RequestAttribute("user") CustomUserDetails user) {
        access.requireInstituteMember(user, instituteId);
        service.opened(instituteId, user.getUserId());
        return ResponseEntity.noContent().build();
    }

    private void requireWholeInstituteAdmin(CustomUserDetails user, String instituteId) {
        access.requireInstituteAdmin(user, instituteId);
        service.requireWholeInstituteAdmin(user.getUserId(), instituteId);
    }
}

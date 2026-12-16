package vacademy.io.assessment_service.features.open_evaluation.portal;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentInstituteMappingRepository;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.EvaluationAccessValidator;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;

/**
 * Dashboard read of the copies a partner sent through the public API, so teachers see on the
 * portal what their system checked. Staff only, bound to the caller's active institute the
 * same way the copy-intake endpoints are.
 */
@RestController
@RequestMapping("/assessment-service/assessment/api-copies/v1")
@RequiredArgsConstructor
public class ApiCopiesPortalController {

    private final ApiCopiesPortalService service;
    private final EvaluationAccessValidator accessValidator;
    private final AssessmentInstituteMappingRepository assessmentInstituteMappingRepository;

    @GetMapping("/list")
    public ResponseEntity<List<ApiCopiesPortalService.ApiCopy>> list(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestParam("assessmentId") String assessmentId,
            @RequestParam("instituteId") String instituteId) {
        accessValidator.requireActiveInstitute(clientId, instituteId);
        accessValidator.requireInstituteMembership(user, instituteId);
        if (assessmentInstituteMappingRepository.findByAssessmentIdAndInstituteId(assessmentId, instituteId).isEmpty()) {
            throw new ForbiddenException("This assessment does not belong to your institute");
        }
        accessValidator.requireStaffRole(user);
        return ResponseEntity.ok(service.list(instituteId, assessmentId));
    }

    @GetMapping("/{attemptId}/checked-copy-link")
    public ResponseEntity<ApiCopiesPortalService.Link> checkedCopyLink(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestParam("instituteId") String instituteId,
            @PathVariable String attemptId) {
        accessValidator.requireActiveInstitute(clientId, instituteId);
        accessValidator.requireInstituteMembership(user, instituteId);
        accessValidator.requireStaffRole(user);
        return ResponseEntity.ok(service.checkedCopyLink(instituteId, attemptId));
    }
}

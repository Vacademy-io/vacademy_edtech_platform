package vacademy.io.assessment_service.features.assessment.controller;


import vacademy.io.assessment_service.core.security.InstituteStaffRoute;
import org.springframework.beans.factory.annotation.Autowired;
import vacademy.io.assessment_service.features.assessment.audit.AssessmentAuditClient;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.assessment_service.features.assessment.dto.AssessmentSaveResponseDto;
import vacademy.io.assessment_service.features.assessment.manager.AssessmentBasicDetailsManager;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Map;

@RestController
@RequestMapping("/assessment-service/assessment/publish/v1")
public class AssessmentPublishController {


    @Autowired
    AssessmentBasicDetailsManager assessmentBasicDetailsManager;

    @Autowired
    AssessmentAuditClient auditClient;


    @PostMapping("/")
    @InstituteStaffRoute(institutes = "#instituteId", assessments = "#assessmentId")
    public ResponseEntity<AssessmentSaveResponseDto> publishAssessment(@RequestAttribute("user") CustomUserDetails user,
                                                                       @RequestBody Map<String, String> data,
                                                                       @RequestParam(name = "assessmentId", required = false) String assessmentId,
                                                                       @RequestParam(name = "instituteId", required = false) String instituteId,
                                                                       @RequestParam String type) {
        ResponseEntity<AssessmentSaveResponseDto> response = assessmentBasicDetailsManager.publishAssessment(user, data, assessmentId, instituteId, type);
        auditClient.record(user, instituteId, AssessmentAuditClient.ACTION_PUBLISH, assessmentId,
                "published assessment " + assessmentId, data);
        return response;
    }

    /** Hide a published test from learners ({@code hidden=true}) or show it again ({@code hidden=false}). */
    @PostMapping("/learner-visibility")
    @InstituteStaffRoute(institutes = "#instituteId", assessments = "#assessmentId")
    public ResponseEntity<AssessmentSaveResponseDto> setLearnerVisibility(@RequestAttribute("user") CustomUserDetails user,
                                                                          @RequestParam(name = "assessmentId") String assessmentId,
                                                                          @RequestParam(name = "instituteId") String instituteId,
                                                                          @RequestParam(name = "hidden") boolean hidden) {
        ResponseEntity<AssessmentSaveResponseDto> response =
                assessmentBasicDetailsManager.setHiddenFromLearners(assessmentId, instituteId, hidden);
        auditClient.record(user, instituteId, AssessmentAuditClient.ACTION_UPDATE, assessmentId,
                (hidden ? "hid assessment from learners " : "showed assessment to learners ") + assessmentId,
                Map.of("hidden", String.valueOf(hidden)));
        return response;
    }
}

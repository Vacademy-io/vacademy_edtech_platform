package vacademy.io.assessment_service.features.learner_assessment.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.assessment_service.features.learner_assessment.dto.LearnerAssessmentStartAssessmentResponse;
import vacademy.io.assessment_service.features.learner_assessment.dto.LearnerAssessmentStartPreviewResponse;
import vacademy.io.assessment_service.features.learner_assessment.dto.StartAssessmentRequest;
import vacademy.io.assessment_service.features.learner_assessment.manager.LearnerAssessmentAttemptStartManager;
import vacademy.io.assessment_service.features.learner_assessment.service.StartRegistrationRule;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.student.dto.BasicParticipantDTO;

@RestController
@RequestMapping("/assessment-service/assessment/learner")
public class StudentAssessmentAttemptStartController {

    @Autowired
    LearnerAssessmentAttemptStartManager learnerAssessmentAttemptStartManager;

    @Autowired
    StartRegistrationRule startRegistrationRule;

    @PostMapping("/assessment-start-preview")
    public ResponseEntity<LearnerAssessmentStartPreviewResponse> startAssessmentPreview(@RequestAttribute("user") CustomUserDetails user,
                                                                                        @RequestHeader(value = "clientId", required = false) String clientId,
                                                                                        @RequestBody BasicParticipantDTO basicParticipantDTO,
                                                                                        @RequestParam(value = "assessment_id") String assessmentId,
                                                                                        @RequestParam(value = "batch_ids", required = false) String batchIds,
                                                                                        @RequestParam(name = "instituteId") String instituteId) {
        // Before the manager's transaction: other services are never asked while a database connection is held.
        StartRegistrationRule.Opening opening = startRegistrationRule.opening(user, clientId, assessmentId, instituteId, batchIds);
        return learnerAssessmentAttemptStartManager.startAssessmentPreview(user, assessmentId, instituteId, batchIds, basicParticipantDTO, opening);
    }

    @PostMapping("/assessment-start-assessment")
    public ResponseEntity<LearnerAssessmentStartAssessmentResponse> startAssessment(@RequestAttribute("user") CustomUserDetails user,
                                                                                    @RequestBody StartAssessmentRequest startAssessmentRequest) {
        return learnerAssessmentAttemptStartManager.startAssessment(user, startAssessmentRequest);
    }

}

package vacademy.io.assessment_service.features.learner_assessment.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.assessment_service.features.learner_assessment.dto.AllStudentAssessmentResponse;
import vacademy.io.assessment_service.features.learner_assessment.dto.StudentAssessmentFilter;
import vacademy.io.assessment_service.features.learner_assessment.manager.LearnerAssessmentGetManager;
import vacademy.io.assessment_service.features.learner_assessment.service.LearnerTestListScope;
import vacademy.io.common.auth.model.CustomUserDetails;

import static vacademy.io.common.core.constants.PageConstants.DEFAULT_PAGE_NUMBER;
import static vacademy.io.common.core.constants.PageConstants.DEFAULT_PAGE_SIZE;

@RestController
@RequestMapping("/assessment-service/assessment/learner")
public class StudentAssessmentGetController {

    @Autowired
    LearnerAssessmentGetManager learnerAssessmentGetManager;

    @Autowired
    LearnerTestListScope learnerTestListScope;

    /** The caller's own tests in the institute they are signed in to. */
    @PostMapping("/assessment-list-filter")
    public ResponseEntity<AllStudentAssessmentResponse> assessmentListFilter(@RequestAttribute("user") CustomUserDetails user,
                                                                             @RequestHeader(value = "clientId", required = false) String clientId,
                                                                             @RequestBody StudentAssessmentFilter adminAssessmentFilter,
                                                                             @RequestParam(value = "pageNo", defaultValue = DEFAULT_PAGE_NUMBER, required = false) int pageNo,
                                                                             @RequestParam(value = "pageSize", defaultValue = DEFAULT_PAGE_SIZE, required = false) int pageSize,
                                                                             @RequestParam(name = "instituteId", required = false) String instituteId) {
        learnerTestListScope.apply(user, clientId, instituteId, adminAssessmentFilter);
        return learnerAssessmentGetManager.assessmentListFilter(user, adminAssessmentFilter, instituteId, pageNo, pageSize);
    }

}

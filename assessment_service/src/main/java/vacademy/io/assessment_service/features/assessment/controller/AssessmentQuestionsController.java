package vacademy.io.assessment_service.features.assessment.controller;


import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.core.security.InstituteStaffRoute;
import org.springframework.beans.factory.annotation.Autowired;
import vacademy.io.assessment_service.features.assessment.service.assessment_get.AssessmentService;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.audit.AssessmentAuditClient;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.assessment_service.features.assessment.dto.AssessmentQuestionPreviewDto;
import vacademy.io.assessment_service.features.assessment.dto.AssessmentSaveResponseDto;
import vacademy.io.assessment_service.features.assessment.dto.create_assessment.AddQuestionsAssessmentDetailsDTO;
import vacademy.io.assessment_service.features.assessment.manager.AssessmentLinkQuestionsManager;
import vacademy.io.assessment_service.features.question_core.dto.QuestionDTO;
import vacademy.io.assessment_service.features.question_bank.dto.EditQuestionPaperDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/assessment-service/assessment/add-questions/create/v1")
public class AssessmentQuestionsController {

    @Autowired
    AssessmentLinkQuestionsManager assessmentLinkQuestionsManager;

    @Autowired
    AssessmentAuditClient auditClient;

    @Autowired
    AssessmentInstituteGuard instituteGuard;

    @Autowired
    AssessmentService assessmentService;

    @PostMapping("/submit")
    @InstituteStaffRoute(institutes = "#instituteId", assessments = "#assessmentId",
            sections = {"#basicAssessmentDetailsDTO?.updatedSections?.![sectionId]",
                    "#basicAssessmentDetailsDTO?.deletedSections?.![sectionId]"},
            questionsUsed = {"#basicAssessmentDetailsDTO?.addedSections?.![questionAndMarking?.![questionId]]",
                    "#basicAssessmentDetailsDTO?.updatedSections?.![questionAndMarking?.![questionId]]"})
    public ResponseEntity<AssessmentSaveResponseDto> saveQuestionsToAssessment(@RequestAttribute("user") CustomUserDetails user,
                                                                               @RequestBody AddQuestionsAssessmentDetailsDTO basicAssessmentDetailsDTO,
                                                                               @RequestParam(name = "assessmentId", required = false) String assessmentId,
                                                                               @RequestParam(name = "instituteId", required = false) String instituteId,
                                                                               @RequestParam String type) {
        ResponseEntity<AssessmentSaveResponseDto> response = assessmentLinkQuestionsManager.saveQuestionsToAssessment(user, basicAssessmentDetailsDTO, assessmentId, instituteId, type);
        auditClient.record(user, instituteId, AssessmentAuditClient.ACTION_UPDATE, assessmentId,
                "updated sections and questions of assessment " + assessmentNameOr(assessmentId), basicAssessmentDetailsDTO);
        return response;
    }

    @GetMapping("/questions-of-sections/full")
    @InstituteStaffRoute(assessments = "#assessmentId", sections = "#sectionIds")
    public Map<String, List<QuestionDTO>> getFullQuestionsOfSection(@RequestAttribute("user") CustomUserDetails user,
                                                                      @RequestParam(name = "assessmentId", required = false) String assessmentId,
                                                                      @RequestParam(name = "sectionIds", required = false) String sectionIds) {
        return assessmentLinkQuestionsManager.getFullQuestionsOfSection(user, assessmentId, sectionIds);
    }

    @PatchMapping("/edit-questions")
    @InstituteStaffRoute(institutes = "#instituteId", assessments = "#assessmentId", questionsChanged = "#body?.updatedQuestions?.![id]")
    public ResponseEntity<Boolean> editQuestions(@RequestAttribute("user") CustomUserDetails user,
                                                 @RequestBody EditQuestionPaperDTO body,
                                                 @RequestParam(name = "assessmentId") String assessmentId,
                                                 @RequestParam(name = "instituteId") String instituteId) {
        Boolean edited = assessmentLinkQuestionsManager.editQuestionsOfAssessment(user, assessmentId, instituteId, body.getUpdatedQuestions());
        if (Boolean.TRUE.equals(edited)) {
            int count = body.getUpdatedQuestions() == null ? 0 : body.getUpdatedQuestions().size();
            auditClient.record(user, instituteId, AssessmentAuditClient.ACTION_EDIT_QUESTION, assessmentId,
                    "edited " + count + (count == 1 ? " question" : " questions") + " of assessment " + assessmentNameOr(assessmentId),
                    body);
        }
        return ResponseEntity.ok(edited);
    }

    private String assessmentNameOr(String assessmentId) {
        try {
            return assessmentService.getAssessmentFromId(assessmentId).map(Assessment::getName).orElse(assessmentId);
        } catch (Exception e) {
            return assessmentId;
        }
    }

    @GetMapping("/questions-of-sections")
    public Map<String, List<AssessmentQuestionPreviewDto>> getQuestionsOfSection(@RequestAttribute("user") CustomUserDetails user,
                                                                                 @RequestParam(name = "assessmentId", required = false) String assessmentId,
                                                                                 @RequestParam(name = "sectionIds", required = false) String sectionIds,
                                                                                 @RequestParam(name = "instituteId", required = false) String instituteId,
                                                                                 @RequestHeader(name = "clientId", required = false) String clientId) {
        // Learners call this route too, so nobody is refused: staff of another institute get the learner view.
        boolean staffView = !AssessmentLinkQuestionsManager.hasStaffAuthority(user)
                || instituteGuard.staffViewAllowed("GET/assessment-service/assessment/add-questions/create/v1/questions-of-sections",
                user, clientId, idsIn(assessmentId), idsIn(sectionIds));
        return assessmentLinkQuestionsManager.getQuestionsOfSectionForCaller(user, assessmentId, sectionIds, instituteId, staffView);
    }

    private static List<String> idsIn(String commaSeparated) {
        return commaSeparated == null ? List.of()
                : java.util.Arrays.stream(commaSeparated.split(",")).map(String::trim).filter(id -> !id.isEmpty()).toList();
    }


}

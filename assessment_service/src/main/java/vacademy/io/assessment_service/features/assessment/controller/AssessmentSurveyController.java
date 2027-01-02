package vacademy.io.assessment_service.features.assessment.controller;

import vacademy.io.assessment_service.core.security.InstituteStaffRoute;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.assessment_service.features.assessment.dto.survey_dto.SurveyOverviewDetailDto;
import vacademy.io.assessment_service.features.assessment.dto.survey_dto.request.IndividualResponseRequestFilter;
import vacademy.io.assessment_service.features.assessment.dto.survey_dto.request.RespondentAllResponseFilter;
import vacademy.io.assessment_service.features.assessment.dto.survey_dto.response.IndividualAllResponse;
import vacademy.io.assessment_service.features.assessment.dto.survey_dto.response.RespondentAllResponse;
import vacademy.io.assessment_service.features.assessment.dto.survey_dto.response.StudentSurveyReportResponse;
import vacademy.io.assessment_service.features.assessment.manager.AssessmentSurveyManager;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

import static vacademy.io.common.auth.config.PageConstants.DEFAULT_PAGE_NUMBER;
import static vacademy.io.common.auth.config.PageConstants.DEFAULT_PAGE_SIZE;

@RestController
@RequestMapping("/assessment-service/assessment/survey")
public class AssessmentSurveyController {

    @Autowired
    AssessmentSurveyManager surveyManager;

    @GetMapping("/get-overview")
    @InstituteStaffRoute(institutes = "#instituteId", assessments = "#assessmentId", sections = "#commaSeparatedSectionIds")
    public ResponseEntity<SurveyOverviewDetailDto> getSurveyOverview(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @RequestParam("instituteId") String instituteId,
            @RequestParam("sectionIds") String commaSeparatedSectionIds,
            @RequestParam("assessmentId") String assessmentId) {
        return surveyManager.getOverViewDetailsForInstitute(userDetails, instituteId, commaSeparatedSectionIds,
                assessmentId);
    }

    @PostMapping("/individual-response")
    @InstituteStaffRoute(institutes = "#instituteId", assessments = "#filter?.assessmentIds", sections = "#filter?.sectionIds")
    public ResponseEntity<IndividualAllResponse> getIndividualResponse(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @RequestBody IndividualResponseRequestFilter filter,
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "pageNo", defaultValue = DEFAULT_PAGE_NUMBER, required = false) int pageNo,
            @RequestParam(value = "pageSize", defaultValue = DEFAULT_PAGE_SIZE, required = false) int pageSize) {
        return surveyManager.getIndividualPaginatedResponse(userDetails, filter, instituteId, pageNo, pageSize);
    }

    @PostMapping("/respondent-response")
    @InstituteStaffRoute(institutes = "#instituteId", assessments = "#filter?.assessmentIds", attempts = "#filter?.attemptIds")
    public ResponseEntity<RespondentAllResponse> getRespondentResponse(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @RequestBody RespondentAllResponseFilter filter,
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "pageNo", defaultValue = DEFAULT_PAGE_NUMBER, required = false) int pageNo,
            @RequestParam(value = "pageSize", defaultValue = DEFAULT_PAGE_SIZE, required = false) int pageSize) {
        return surveyManager.getRespondentResponseForEachQuestion(userDetails, filter, instituteId, pageNo, pageSize);
    }

    @GetMapping("/setup")
    @InstituteStaffRoute(institutes = "#instituteId", assessments = "#assessmentId")
    public ResponseEntity<List<String>> setupForSurvey(@RequestAttribute("user") CustomUserDetails userDetails,
            @RequestParam("instituteId") String instituteId,
            @RequestParam("assessmentId") String assessmentId) {
        return surveyManager.createSetupForSurvey(userDetails, instituteId, assessmentId);
    }

    @GetMapping("/student-report")
    public ResponseEntity<StudentSurveyReportResponse> getStudentSurveyReport(
            @RequestAttribute("user") CustomUserDetails userDetails,
            @RequestParam("assessmentId") String assessmentId,
            @RequestParam("instituteId") String instituteId) {
        return surveyManager.getStudentSurveyReport(userDetails, assessmentId, userDetails.getUserId(), instituteId);
    }

}

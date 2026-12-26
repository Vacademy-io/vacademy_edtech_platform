package vacademy.io.assessment_service.features.learner_assessment.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.StudentReportFilter;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.StudentReportDto;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.StudentReportOverallDetailDto;
import vacademy.io.assessment_service.features.assessment.service.aireport.AiReportWebData;
import vacademy.io.assessment_service.features.learner_assessment.dto.SmartLeaderboardDto;
import vacademy.io.assessment_service.features.learner_assessment.dto.StudentComparisonDto;
import vacademy.io.assessment_service.features.learner_assessment.scope.LearnerReportListFilter;
import vacademy.io.assessment_service.features.learner_assessment.service.LeaderboardAccess;
import vacademy.io.assessment_service.features.learner_assessment.service.LeaderboardCaller;
import vacademy.io.assessment_service.features.learner_assessment.service.LearnerReportService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Map;

import static vacademy.io.common.core.constants.PageConstants.DEFAULT_PAGE_NUMBER;
import static vacademy.io.common.core.constants.PageConstants.DEFAULT_PAGE_SIZE;

@RestController
@RequestMapping("/assessment-service/assessment/learner/report")
public class LearnerReportController {

    @Autowired
    private LearnerReportService learnerReportService;

    @Autowired
    private LeaderboardAccess leaderboardAccess;

    @Autowired
    private LearnerReportListFilter learnerReportListFilter;

    @PostMapping("/list")
    public ResponseEntity<Page<StudentReportDto>> getStudentReportList(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestBody StudentReportFilter filter,
            @RequestParam(name = "instituteId") String instituteId,
            @RequestParam(value = "pageNo", defaultValue = DEFAULT_PAGE_NUMBER, required = false) int pageNo,
            @RequestParam(value = "pageSize", defaultValue = DEFAULT_PAGE_SIZE, required = false) int pageSize) {
        learnerReportListFilter.apply(user, clientId, instituteId, filter);
        return learnerReportService.getStudentReportList(user, instituteId, filter, pageNo, pageSize);
    }

    @GetMapping("/detail")
    public ResponseEntity<StudentReportOverallDetailDto> getStudentReportDetail(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestParam(name = "assessmentId") String assessmentId,
            @RequestParam(name = "attemptId") String attemptId,
            @RequestParam(name = "instituteId") String instituteId) {
        return learnerReportService.getStudentReportDetail(user, assessmentId, attemptId, instituteId);
    }

    @GetMapping("/comparison")
    public ResponseEntity<StudentComparisonDto> getComparisonData(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestParam(name = "assessmentId") String assessmentId,
            @RequestParam(name = "attemptId") String attemptId,
            @RequestParam(name = "instituteId") String instituteId) {
        return learnerReportService.getComparisonData(user, assessmentId, attemptId, instituteId);
    }

    /** AI-annotated copy data: OCR layout map + all annotations for the attempt. */
    @GetMapping("/annotated-copy")
    public ResponseEntity<vacademy.io.assessment_service.features.learner_assessment.dto.LearnerAnnotatedCopyDto> getAnnotatedCopy(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestParam(name = "assessmentId") String assessmentId,
            @RequestParam(name = "attemptId") String attemptId) {
        return ResponseEntity.ok(learnerReportService.getAnnotatedCopy(user, assessmentId, attemptId));
    }

    /** For the people of the test: registered learners, staff of its institute, platform super admins. */
    @GetMapping("/leaderboard")
    public ResponseEntity<SmartLeaderboardDto> getStudentLeaderboard(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId,
            @RequestParam(name = "assessmentId") String assessmentId,
            @RequestParam(name = "instituteId") String instituteId) {
        LeaderboardCaller caller = leaderboardAccess.check(user, clientId, assessmentId, instituteId);
        return learnerReportService.getStudentLeaderboard(user, assessmentId, instituteId, caller);
    }

    @GetMapping("/option-distribution")
    public ResponseEntity<Map<String, Map<String, Double>>> getOptionDistribution(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestParam(name = "assessmentId") String assessmentId,
            @RequestParam(name = "attemptId") String attemptId,
            @RequestParam(name = "instituteId") String instituteId) {
        return learnerReportService.getOptionDistribution(user, assessmentId, attemptId, instituteId);
    }

    @GetMapping("/pdf")
    public ResponseEntity<byte[]> getStudentReportPdf(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestParam(name = "assessmentId") String assessmentId,
            @RequestParam(name = "attemptId") String attemptId,
            @RequestParam(name = "instituteId") String instituteId) {
        return learnerReportService.getStudentReportPdf(user, assessmentId, attemptId, instituteId);
    }

    @GetMapping("/ai-pdf")
    public ResponseEntity<byte[]> getAiReportPdf(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestParam(name = "assessmentId") String assessmentId,
            @RequestParam(name = "attemptId", required = false) String attemptId,
            @RequestParam(name = "instituteId") String instituteId) {
        return learnerReportService.getAiReportPdf(user, assessmentId, attemptId, instituteId);
    }

    /** The same AI report as /ai-pdf, as an HTML page ({"html": ...}) for the learner app's screen. */
    @GetMapping("/ai-html")
    public ResponseEntity<Map<String, String>> getAiReportWebHtml(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestParam(name = "assessmentId") String assessmentId,
            @RequestParam(name = "attemptId", required = false) String attemptId,
            @RequestParam(name = "instituteId") String instituteId) {
        return learnerReportService.getAiReportWebHtml(user, assessmentId, attemptId, instituteId);
    }

    /** The same AI report as /ai-pdf, as data, for the learner app's on-screen cards and charts. */
    @GetMapping("/ai-data")
    public ResponseEntity<AiReportWebData> getAiReportWebData(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestParam(name = "assessmentId") String assessmentId,
            @RequestParam(name = "attemptId", required = false) String attemptId,
            @RequestParam(name = "instituteId") String instituteId) {
        return learnerReportService.getAiReportWebData(user, assessmentId, attemptId, instituteId);
    }
}

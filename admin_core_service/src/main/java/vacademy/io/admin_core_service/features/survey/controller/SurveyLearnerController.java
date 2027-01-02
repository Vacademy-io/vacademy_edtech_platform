package vacademy.io.admin_core_service.features.survey.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.StaffRouteGuard;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.AvailableSurvey;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.RespondentSurvey;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.SubmitRequest;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.SubmitResponse;
import vacademy.io.admin_core_service.features.survey.service.SurveyRespondentService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/**
 * Surveys for a signed-in member of the institute, learner or staff. The caller is always the
 * token's own user; staff fill the surveys opened to staff, learners those opened to learners.
 */
@RestController
@RequestMapping("/admin-core-service/survey/v1/respond")
@RequiredArgsConstructor
public class SurveyLearnerController {

    private final SurveyRespondentService service;
    private final StaffRouteGuard staffRouteGuard;

    @GetMapping("/list")
    public ResponseEntity<List<AvailableSurvey>> list(@RequestParam("instituteId") String instituteId,
                                                      @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.validator().guardMember("survey.respond.list", user, instituteId);
        return ResponseEntity.ok(service.available(instituteId, user.getUserId(), isStaff(user, instituteId)));
    }

    @GetMapping("/{surveyId}")
    public ResponseEntity<RespondentSurvey> get(@PathVariable("surveyId") String surveyId,
                                                @RequestParam("instituteId") String instituteId,
                                                @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.validator().guardMember("survey.respond.get", user, instituteId);
        return ResponseEntity.ok(service.forRespondent(instituteId, surveyId, user.getUserId(),
                isStaff(user, instituteId)));
    }

    @PostMapping("/{surveyId}/submit")
    public ResponseEntity<SubmitResponse> submit(@PathVariable("surveyId") String surveyId,
                                                 @RequestParam("instituteId") String instituteId,
                                                 @RequestBody SubmitRequest body,
                                                 @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.validator().guardMember("survey.respond.submit", user, instituteId);
        return ResponseEntity.ok(service.submitSignedIn(instituteId, surveyId, user.getUserId(),
                isStaff(user, instituteId), body));
    }

    private boolean isStaff(CustomUserDetails user, String instituteId) {
        return staffRouteGuard.validator().isStaffOfInstitute(user, instituteId);
    }
}

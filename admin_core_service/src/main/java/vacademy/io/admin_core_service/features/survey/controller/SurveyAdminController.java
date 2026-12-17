package vacademy.io.admin_core_service.features.survey.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.StaffRouteGuard;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Results;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.StatusRequest;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Survey;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.SurveyRow;
import vacademy.io.admin_core_service.features.survey.service.SurveyResultsService;
import vacademy.io.admin_core_service.features.survey.service.SurveyService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** Building surveys and reading their results. Institute staff only. */
@RestController
@RequestMapping("/admin-core-service/survey/v1")
@RequiredArgsConstructor
public class SurveyAdminController {

    private final SurveyService service;
    private final SurveyResultsService results;
    private final StaffRouteGuard staffRouteGuard;

    @GetMapping("/list")
    public ResponseEntity<List<SurveyRow>> list(@RequestParam("instituteId") String instituteId,
                                                @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("survey.list", user, instituteId);
        return ResponseEntity.ok(service.list(instituteId));
    }

    @GetMapping("/{surveyId}")
    public ResponseEntity<Survey> get(@PathVariable("surveyId") String surveyId,
                                      @RequestParam("instituteId") String instituteId,
                                      @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("survey.get", user, instituteId);
        return ResponseEntity.ok(service.get(instituteId, surveyId));
    }

    @PostMapping("/create")
    public ResponseEntity<Survey> create(@RequestParam("instituteId") String instituteId,
                                         @RequestBody Survey body,
                                         @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("survey.create", user, instituteId);
        return ResponseEntity.ok(service.create(instituteId, user.getUserId(), body));
    }

    @PutMapping("/{surveyId}")
    public ResponseEntity<Survey> update(@PathVariable("surveyId") String surveyId,
                                         @RequestParam("instituteId") String instituteId,
                                         @RequestBody Survey body,
                                         @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("survey.update", user, instituteId);
        return ResponseEntity.ok(service.update(instituteId, surveyId, body));
    }

    @PostMapping("/{surveyId}/status")
    public ResponseEntity<Survey> status(@PathVariable("surveyId") String surveyId,
                                         @RequestParam("instituteId") String instituteId,
                                         @RequestBody StatusRequest body,
                                         @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("survey.status", user, instituteId);
        return ResponseEntity.ok(service.setStatus(instituteId, surveyId, body == null ? null : body.getStatus()));
    }

    @DeleteMapping("/{surveyId}")
    public ResponseEntity<Void> delete(@PathVariable("surveyId") String surveyId,
                                       @RequestParam("instituteId") String instituteId,
                                       @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("survey.delete", user, instituteId);
        service.delete(instituteId, surveyId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{surveyId}/results")
    public ResponseEntity<Results> results(@PathVariable("surveyId") String surveyId,
                                           @RequestParam("instituteId") String instituteId,
                                           @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("survey.results", user, instituteId);
        return ResponseEntity.ok(results.results(instituteId, surveyId));
    }

    @GetMapping("/{surveyId}/export")
    public ResponseEntity<byte[]> export(@PathVariable("surveyId") String surveyId,
                                         @RequestParam("instituteId") String instituteId,
                                         @RequestAttribute("user") CustomUserDetails user) {
        staffRouteGuard.staffOfInstitute("survey.export", user, instituteId);
        byte[] body = results.exportCsv(instituteId, surveyId).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"survey-responses.csv\"")
                .contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
                .body(body);
    }
}

package vacademy.io.admin_core_service.features.absence_followup.controller;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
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
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.absence_followup.service.AbsenceFollowupService;
import vacademy.io.admin_core_service.features.absence_followup.service.AbsenceFollowupSettings;
import vacademy.io.admin_core_service.features.absence_followup.service.AbsenceMessages;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Staff: the absence follow-up list, saving call feedback, badges, the wording and a dry run. */
@RestController
@RequestMapping("/admin-core-service/absence-followup/v1")
@RequiredArgsConstructor
public class AbsenceFollowupController {

    private final AbsenceFollowupService service;
    private final InstituteAccessValidator access;

    /** status = open (default) | done | closed | all. */
    @GetMapping("/list")
    public ResponseEntity<Map<String, Object>> list(@RequestParam("instituteId") String instituteId,
                                                    @RequestParam(value = "status", required = false) String status,
                                                    @RequestAttribute("user") CustomUserDetails user) {
        access.requireInstituteStaffOrSuperAdmin(user, instituteId);
        AbsenceFollowupSettings s = service.settings(instituteId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", s.enabled());
        out.put("count_from", s.countFrom() == null ? null : s.countFrom().toString());
        out.put("items", service.list(instituteId, status));
        return ResponseEntity.ok(out);
    }

    @PostMapping("/{id}/feedback")
    public ResponseEntity<Map<String, Object>> feedback(@PathVariable String id,
                                                        @RequestParam("instituteId") String instituteId,
                                                        @RequestBody FeedbackRequest req,
                                                        @RequestAttribute("user") CustomUserDetails user) {
        access.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(service.saveFeedback(instituteId, id, req.getText(), Boolean.TRUE.equals(req.getDone()),
                user.getUserId(), user.getFullName()));
    }

    /** Open follow-ups of a page of learners: userId → [{package_session_id, stage, missed_count, status}]. */
    @PostMapping("/for-users")
    public ResponseEntity<Map<String, Object>> forUsers(@RequestParam("instituteId") String instituteId,
                                                        @RequestBody UsersRequest req,
                                                        @RequestAttribute("user") CustomUserDetails user) {
        access.requireInstituteStaffOrSuperAdmin(user, instituteId);
        boolean on = service.settings(instituteId).enabled();
        return ResponseEntity.ok(Map.of("enabled", on,
                "stages", on ? service.stagesOf(instituteId, req.getUserIds()) : Map.of()));
    }

    /** Default and saved wording, the WhatsApp templates to register, and the fill-in words. */
    @GetMapping("/messages")
    public ResponseEntity<Map<String, Object>> messages(@RequestParam("instituteId") String instituteId,
                                                        @RequestAttribute("user") CustomUserDetails user) {
        access.requireInstituteStaffOrSuperAdmin(user, instituteId);
        AbsenceFollowupSettings s = service.settings(instituteId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("defaults", AbsenceMessages.DEFAULTS);
        out.put("current", s.messages());
        out.put("whatsapp", AbsenceMessages.whatsappTemplates(s.messages()));
        out.put("placeholders", AbsenceMessages.PLACEHOLDERS);
        out.put("student_automation", service.workflowBound(instituteId, "LEARNER_ABSENCE"));
        out.put("staff_automation", service.workflowBound(instituteId, "LEARNER_ABSENCE_STAFF_ALERT"));
        return ResponseEntity.ok(out);
    }

    /**
     * What the count would find right now with the saved settings (even while switched off), writing
     * and sending nothing: follow-ups by stage, how many learners would be messaged and flagged.
     */
    @GetMapping("/preview")
    public ResponseEntity<AbsenceFollowupService.PassResult> preview(@RequestParam("instituteId") String instituteId,
                                                                     @RequestParam(value = "from", required = false) String from,
                                                                     @RequestAttribute("user") CustomUserDetails user) {
        access.requireInstituteAdminOrSuperAdmin(user, instituteId);
        java.time.LocalDate day = from == null || from.isBlank() ? null : java.time.LocalDate.parse(from);
        return ResponseEntity.ok(service.evaluate(new AbsenceFollowupService.InstituteRow(instituteId,
                service.settings(instituteId)), true, day));
    }

    @Data
    public static class FeedbackRequest {
        private String text;
        private Boolean done;
    }

    @Data
    public static class UsersRequest {
        @JsonProperty("user_ids")
        private List<String> userIds;
    }
}

package vacademy.io.admin_core_service.features.slide_simulation;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.common.auth.model.CustomUserDetails;

/** The record of a simulation slide for staff (institute staff, slide in one of its courses). */
@RestController
@RequestMapping("/admin-core-service/slide-activity/admin/v1")
@RequiredArgsConstructor
public class SlideSimAdminController {

    private final SlideSimService service;

    /** The slide's attempts, its parts, and what the class did step by step. */
    @GetMapping("/sim/attempts")
    public ResponseEntity<SlideSimService.SlideRecord> attempts(@RequestParam String slideId,
            @RequestParam String instituteId,
            @RequestParam(required = false) String packageSessionId,
            @RequestParam(defaultValue = "200") int limit,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(service.slideRecord(user, slideId, instituteId, packageSessionId, limit));
    }

    /** One attempt with every event, in order. */
    @GetMapping("/sim/attempt")
    public ResponseEntity<SlideSimService.AttemptDetail> attempt(@RequestParam String attemptId,
            @RequestParam String instituteId,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(service.attemptDetail(user, attemptId, instituteId));
    }
}

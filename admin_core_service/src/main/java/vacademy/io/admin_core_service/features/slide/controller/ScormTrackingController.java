package vacademy.io.admin_core_service.features.slide.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.StaffRouteGuard;
import vacademy.io.admin_core_service.features.slide.dto.ScormLearnerAnswersDTO;
import vacademy.io.admin_core_service.features.slide.dto.ScormTrackingDTO;
import vacademy.io.admin_core_service.features.slide.service.ScormLearnerAnswersService;
import vacademy.io.admin_core_service.features.slide.service.ScormTrackingService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

@RestController
@RequestMapping("/admin-core-service/scorm/tracking/v1")
@RequiredArgsConstructor
public class ScormTrackingController {

    private final ScormTrackingService scormTrackingService;
    private final ScormLearnerAnswersService scormLearnerAnswersService;
    private final StaffRouteGuard staffRouteGuard;

    @GetMapping("/{slideId}/initialize")
    public ResponseEntity<ScormTrackingDTO> initialize(@PathVariable String slideId,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        return ResponseEntity.ok(scormTrackingService.initializeSession(userDetails.getUserId(), slideId));
    }

    @PostMapping("/{slideId}/commit")
    public ResponseEntity<Void> commit(@PathVariable String slideId, @RequestBody ScormTrackingDTO trackingDTO,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        scormTrackingService.commitSession(userDetails.getUserId(), slideId, trackingDTO);
        return ResponseEntity.ok().build();
    }

    /** Staff only: a learner's SCORM attempts on a slide with the per-question answers. */
    @GetMapping("/{slideId}/admin/learner-answers")
    public ResponseEntity<List<ScormLearnerAnswersDTO>> learnerAnswers(@PathVariable String slideId,
            @RequestParam String userId,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        staffRouteGuard.staff("GET:/admin-core-service/scorm/tracking/v1/{slideId}/admin/learner-answers",
                userDetails);
        return ResponseEntity.ok(scormLearnerAnswersService.getLearnerAnswers(userId, slideId));
    }
}

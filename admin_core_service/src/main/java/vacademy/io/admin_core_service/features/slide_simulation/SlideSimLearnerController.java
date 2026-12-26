package vacademy.io.admin_core_service.features.slide_simulation;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.common.auth.model.CustomUserDetails;

/** What the signed-in learner did in a simulation slide. The learner is always the token holder. */
@RestController
@RequestMapping("/admin-core-service/slide-activity/learner/v1")
@RequiredArgsConstructor
public class SlideSimLearnerController {

    private final SlideSimService service;

    @PostMapping("/sim/events")
    public ResponseEntity<SlideSimService.Saved> events(@RequestBody SlideSimService.Batch body,
            @RequestAttribute("user") CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId) {
        return ResponseEntity.ok(service.record(user, clientId, body));
    }

    /** How a Simulation slide is used, the attempts the learner has left, and their own attempts so far. */
    @GetMapping("/sim/status")
    public ResponseEntity<SlideSimService.Status> status(@RequestParam String slideId,
            @RequestParam(required = false) String packageSessionId,
            @RequestParam(required = false) String chapterId,
            @RequestAttribute("user") CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId) {
        return ResponseEntity.ok(service.status(user, clientId, slideId, packageSessionId, chapterId));
    }
}

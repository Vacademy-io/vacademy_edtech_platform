package vacademy.io.admin_core_service.features.learner_review.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.learner_review.dto.ChapterMasteryDTO;
import vacademy.io.admin_core_service.features.learner_review.dto.ReviewAnswerDTO;
import vacademy.io.admin_core_service.features.learner_review.dto.ReviewCardDTO;
import vacademy.io.admin_core_service.features.learner_review.dto.ReviewIngestDTO;
import vacademy.io.admin_core_service.features.learner_review.service.LearnerReviewService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;

/** A learner's own review queue and chapter mastery. The user always comes from the token. */
@RestController
@RequestMapping("/admin-core-service/learner-review/v1")
public class LearnerReviewController {

    private final LearnerReviewService service;

    public LearnerReviewController(LearnerReviewService service) {
        this.service = service;
    }

    @PostMapping("/cards")
    public ResponseEntity<Map<String, Integer>> ingest(
            @RequestBody ReviewIngestDTO body,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(Map.of("stored", service.ingest(user.getUserId(), body)));
    }

    @GetMapping("/due")
    public ResponseEntity<List<ReviewCardDTO>> due(
            @RequestParam("institute_id") String instituteId,
            @RequestParam(value = "course_id", required = false) String courseId,
            @RequestParam(value = "limit", defaultValue = "20") int limit,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(service.due(user.getUserId(), instituteId, courseId, limit));
    }

    @GetMapping("/count")
    public ResponseEntity<Map<String, Long>> count(
            @RequestParam("institute_id") String instituteId,
            @RequestParam(value = "course_id", required = false) String courseId,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(Map.of("due", service.dueCount(user.getUserId(), instituteId, courseId)));
    }

    @PostMapping("/cards/{id}/review")
    public ResponseEntity<ReviewCardDTO> review(
            @PathVariable String id,
            @RequestBody ReviewAnswerDTO body,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(service.recordReview(user.getUserId(), id, body.isRemembered()));
    }

    @GetMapping("/mastery")
    public ResponseEntity<List<ChapterMasteryDTO>> mastery(
            @RequestParam("course_id") String courseId,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(service.mastery(user.getUserId(), courseId));
    }
}

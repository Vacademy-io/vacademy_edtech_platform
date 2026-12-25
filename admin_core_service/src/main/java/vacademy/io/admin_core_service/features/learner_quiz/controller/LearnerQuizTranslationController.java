package vacademy.io.admin_core_service.features.learner_quiz.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.learner_quiz.dto.QuizTranslationResponse;
import vacademy.io.admin_core_service.features.learner_quiz.service.QuizTranslationService;
import vacademy.io.common.auth.model.CustomUserDetails;

/** Side-by-side translation of a quiz, for the signed-in learner (or staff previewing it). */
@RestController
@RequestMapping("/admin-core-service/learner-tracking/quiz-attempt/v1")
@RequiredArgsConstructor
public class LearnerQuizTranslationController {

    private final QuizTranslationService service;

    @GetMapping("/translation")
    public ResponseEntity<QuizTranslationResponse> translation(@RequestParam("slideId") String slideId,
            @RequestParam(value = "packageSessionId", required = false) String packageSessionId,
            @RequestAttribute("user") CustomUserDetails user,
            @RequestHeader(value = "clientId", required = false) String clientId) {
        return ResponseEntity.ok(service.forLearner(user, slideId, packageSessionId, clientId));
    }
}

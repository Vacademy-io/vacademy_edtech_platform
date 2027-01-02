package vacademy.io.assessment_service.features.learner_assessment.manager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.AssessmentWorkflowEventPublisher;
import vacademy.io.assessment_service.features.assessment.service.StudentAttemptService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.AiEvaluationSubmissionEnqueuer;
import vacademy.io.assessment_service.features.learner_assessment.dto.AssessmentAttemptUpdateRequest;
import vacademy.io.assessment_service.features.learner_assessment.service.AssessmentLLMAnalyticsService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What a hand-in calls once its paper is stored, and in which order. */
class LearnerHandInTest {

    private static final String PAPER = "{\"clientLastSync\":\"2026-11-05T08:30:15.250Z\"}";

    private final StudentAttemptRepository attempts = mock(StudentAttemptRepository.class);
    private final StudentAttemptService service = mock(StudentAttemptService.class);
    private final AiEvaluationSubmissionEnqueuer aiQueue = mock(AiEvaluationSubmissionEnqueuer.class);
    private final CustomUserDetails learner = mock(CustomUserDetails.class);
    private final LearnerAssessmentAttemptStatusManager manager = new LearnerAssessmentAttemptStatusManager();
    private final Assessment assessment = new Assessment();
    private final StudentAttempt attempt = new StudentAttempt();

    @BeforeEach
    void aRunningAttempt() {
        when(learner.getUserId()).thenReturn("learner");
        assessment.setId("test");
        AssessmentUserRegistration registration = new AssessmentUserRegistration();
        registration.setUserId("learner");
        registration.setAssessment(assessment);
        attempt.setId("a");
        attempt.setRegistration(registration);
        attempt.setStatus("LIVE");
        when(attempts.findById("a")).thenReturn(Optional.of(attempt));
        when(service.updateStudentAttempt(attempt)).thenReturn(attempt);

        manager.studentAttemptRepository = attempts;
        manager.studentAttemptService = service;
        manager.aiEvaluationSubmissionEnqueuer = aiQueue;
        manager.assessmentLLMAnalyticsService = mock(AssessmentLLMAnalyticsService.class);
        manager.assessmentWorkflowEventPublisher = mock(AssessmentWorkflowEventPublisher.class);
    }

    @Test
    void theAttemptIsKeptOnlyToReadOnceItsMarksJobHasItAndBeforeTheAiQueueIsAsked() {
        assertThat(manager.submitAssessment(learner, "test", "a", new AssessmentAttemptUpdateRequest(PAPER, null)).getBody())
                .isEqualTo("Done");

        InOrder order = inOrder(service, aiQueue);
        order.verify(service).updateStudentAttempt(attempt);
        order.verify(service).updateStudentAttemptResultAfterMarksCalculationAsync(Optional.of(attempt));
        order.verify(service).keepOnlyToRead(attempt);
        order.verify(aiQueue).enqueueIfEnabled(attempt, assessment);
    }
}

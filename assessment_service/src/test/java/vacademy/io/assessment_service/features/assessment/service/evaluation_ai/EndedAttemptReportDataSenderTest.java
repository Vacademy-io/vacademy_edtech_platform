package vacademy.io.assessment_service.features.assessment.service.evaluation_ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.client.AdminCoreServiceClient;
import vacademy.io.assessment_service.features.learner_assessment.service.AssessmentDataEnrichmentService;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Which clock-ended attempts reach the AI analysis, and how they are tagged. */
class EndedAttemptReportDataSenderTest {

    private StudentAttemptRepository attempts;
    private AssessmentDataEnrichmentService enrichment;
    private AdminCoreServiceClient adminCore;
    private EndedAttemptReportDataSender sender;

    @BeforeEach
    void setUp() {
        attempts = mock(StudentAttemptRepository.class);
        enrichment = mock(AssessmentDataEnrichmentService.class);
        adminCore = mock(AdminCoreServiceClient.class);
        sender = new EndedAttemptReportDataSender(attempts, enrichment, adminCore, mock(PlatformTransactionManager.class));
        ReflectionTestUtils.setField(sender, "enabled", true);
        when(enrichment.buildEnrichedAssessmentData(any(), anyString(), any(), any(), any(), anyInt(), any()))
                .thenAnswer(inv -> new HashMap<>(Map.of("assessmentId", "as1")));
    }

    private StudentAttempt attempt(String status, String attemptData, String userId) {
        Assessment assessment = new Assessment();
        assessment.setId("as1");
        AssessmentUserRegistration registration = new AssessmentUserRegistration();
        registration.setUserId(userId);
        registration.setInstituteId("inst");
        registration.setAssessment(assessment);
        StudentAttempt attempt = new StudentAttempt();
        attempt.setId("a1");
        attempt.setStatus(status);
        attempt.setAttemptData(attemptData);
        attempt.setRegistration(registration);
        when(attempts.findById("a1")).thenReturn(Optional.of(attempt));
        return attempt;
    }

    @Test
    void anEndedAttemptWithAnswersIsSentTaggedTimeExpired() {
        attempt("ENDED", "{\"sections\":[]}", "u1");

        assertThat(sender.build("a1")).containsEntry("analysis_trigger", "time_expired");
    }

    @Test
    void anAttemptStillLiveIsNotSent() {
        attempt("LIVE", "{\"sections\":[]}", "u1");

        assertThat(sender.build("a1")).isNull();
    }

    @Test
    void anAttemptWithNoAnswersAtAllIsNotSent() {
        attempt("ENDED", null, "u1");

        assertThat(sender.build("a1")).isNull();
    }

    @Test
    void anAttemptWithoutALearnerIsNotSent() {
        attempt("ENDED", "{\"sections\":[]}", null);

        assertThat(sender.build("a1")).isNull();
    }

    @Test
    void anEnrichmentFailureIsNotSent() {
        attempt("ENDED", "{\"sections\":[]}", "u1");
        when(enrichment.buildEnrichedAssessmentData(any(), anyString(), any(), any(), any(), anyInt(), any()))
                .thenAnswer(inv -> new HashMap<>(Map.of("enrichmentError", "boom")));

        assertThat(sender.build("a1")).isNull();
    }

    @Test
    void sendNowDoesNothingWhenAnalyticsIsOff() {
        ReflectionTestUtils.setField(sender, "enabled", false);

        assertThat(sender.sendNow("a1")).isFalse();
        verify(adminCore, never()).saveAssessmentRawDataAsync(any());
    }
}

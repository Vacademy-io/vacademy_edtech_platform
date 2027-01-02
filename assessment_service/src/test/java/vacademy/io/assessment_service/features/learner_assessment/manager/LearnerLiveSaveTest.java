package vacademy.io.assessment_service.features.learner_assessment.manager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.announcement.service.AnnouncementService;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.AttemptDataParserService;
import vacademy.io.assessment_service.features.assessment.service.StudentAttemptService;
import vacademy.io.assessment_service.features.learner_assessment.dto.AssessmentAttemptUpdateRequest;
import vacademy.io.assessment_service.features.learner_assessment.dto.response.LearnerUpdateStatusResponse;
import vacademy.io.assessment_service.features.learner_assessment.service.RestartAssessmentService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.core.utils.DateUtil;

import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * What a save of a running attempt calls, in which order, and how it is answered: also when the
 * attempt was handed in or ended while the save was on its way.
 */
class LearnerLiveSaveTest {

    private static final String CLIENT_TIME = "2026-11-05T08:30:15.250Z";
    private static final String PAPER = "{\"clientLastSync\":\"" + CLIENT_TIME + "\"}";

    private final StudentAttemptRepository attempts = mock(StudentAttemptRepository.class);
    private final StudentAttemptService service = mock(StudentAttemptService.class);
    private final AnnouncementService announcements = mock(AnnouncementService.class);
    private final CustomUserDetails learner = mock(CustomUserDetails.class);
    private final LearnerAssessmentAttemptStatusManager manager = new LearnerAssessmentAttemptStatusManager();
    private final RestartAssessmentService restarts = new RestartAssessmentService();
    private StudentAttempt attempt;

    @BeforeEach
    void aRunningAttempt() {
        when(learner.getUserId()).thenReturn("learner");
        Assessment assessment = new Assessment();
        assessment.setId("test");
        assessment.setEvaluationType("AUTO");
        assessment.setDurationDistribution("ASSESSMENT");
        AssessmentUserRegistration registration = new AssessmentUserRegistration();
        registration.setUserId("learner");
        registration.setAssessment(assessment);
        attempt = new StudentAttempt();
        attempt.setId("a");
        attempt.setRegistration(registration);
        attempt.setStatus("LIVE");
        attempt.setMaxTime(60);
        attempt.setStartTime(new Date());
        attempt.setAttemptData("{}");
        when(attempts.findById("a")).thenReturn(Optional.of(attempt));
        when(attempts.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(announcements.createBasicLevelAnnouncementDto(any())).thenReturn(List.of());
        when(service.updateStudentAttemptWithTotalAfterMarksCalculationAsync(any()))
                .thenReturn(CompletableFuture.completedFuture(attempt));

        manager.studentAttemptRepository = attempts;
        manager.studentAttemptService = service;
        manager.announcementService = announcements;
        manager.attemptDataParserService = new AttemptDataParserService();
        ReflectionTestUtils.setField(restarts, "studentAttemptService", service);
        ReflectionTestUtils.setField(restarts, "attemptDataParserService", new AttemptDataParserService());
    }

    private LearnerUpdateStatusResponse save() {
        return manager.updateLearnerStatus(learner, "test", "a", new AssessmentAttemptUpdateRequest(PAPER, null)).getBody();
    }

    @Test
    void aSaveThatIsStoredIsScoredFromTheNewPaper() {
        when(service.saveRunningAttempt(attempt)).thenAnswer(inv -> {
            assertThat(attempt.getAttemptData()).isEqualTo(PAPER);
            assertThat(attempt.getServerLastSync()).isCloseTo(new Date(), 10_000);
            assertThat(attempt.getClientLastSync()).isEqualTo(DateUtil.convertStringToDate(CLIENT_TIME));
            return true;
        });

        assertThat(save().getMaxTimeMinutes()).isEqualTo(60);

        InOrder order = inOrder(attempts, service);
        order.verify(attempts).findById("a");
        order.verify(service).saveRunningAttempt(attempt);
        order.verify(service).updateStudentAttemptWithTotalAfterMarksCalculationAsync(Optional.of(attempt));
        verifyNoMoreInteractions(attempts, service);
    }

    @Test
    void aSaveThatIsNotStoredIsNotScoredAndIsAnsweredLikeAnyOther() {
        when(service.saveRunningAttempt(attempt)).thenReturn(true, false, true);
        LearnerUpdateStatusResponse usual = save();

        assertThat(save()).usingRecursiveComparison().isEqualTo(usual);

        verify(service).updateStudentAttemptWithTotalAfterMarksCalculationAsync(any());
        verify(attempts, never()).save(any());

        // The attempt is not marked as being scored: a stored save is scored again.
        save();
        verify(service, times(2)).updateStudentAttemptWithTotalAfterMarksCalculationAsync(any());
    }

    @Test
    void aSaveOfAnEndedAttemptIsStoredWithItsWholeRowAndScored() {
        attempt.setStatus("ENDED");

        save();

        InOrder order = inOrder(attempts, service);
        order.verify(attempts).findById("a");
        order.verify(attempts).save(attempt);
        order.verify(service).updateStudentAttemptWithTotalAfterMarksCalculationAsync(Optional.of(attempt));
        verifyNoMoreInteractions(attempts, service);
    }

    // ---- a restart

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aRestartWithANewerPaperIsAnsweredTheSameWhetherItIsStoredOrNot(boolean stored) {
        attempt.setServerLastSync(new Date(0));
        when(service.saveRunningAttempt(attempt)).thenAnswer(inv -> {
            assertThat(attempt.getAttemptData()).isEqualTo(PAPER);
            assertThat(attempt.getServerLastSync()).isCloseTo(new Date(), 10_000);
            assertThat(attempt.getClientLastSync()).isEqualTo(DateUtil.convertStringToUTCDate(CLIENT_TIME));
            return stored;
        });

        List<LearnerUpdateStatusResponse.DurationResponse> left = restart();

        assertThat(left).singleElement().satisfies(whole -> {
            assertThat(whole.getId()).isEqualTo("test");
            assertThat(whole.getType()).isEqualTo("ASSESSMENT");
            assertThat(whole.getNewMaxTimeInSeconds()).isBetween(3_500L, 3_600L);
        });
        verify(service).saveRunningAttempt(attempt);
        verifyNoMoreInteractions(service);
    }

    @Test
    void aRestartWithAnOlderPaperStoresNothing() {
        attempt.setServerLastSync(new Date(DateUtil.convertStringToUTCDate(CLIENT_TIME).getTime() + 1));

        assertThat(restart()).hasSize(1);

        assertThat(attempt.getAttemptData()).isEqualTo("{}");
        verifyNoMoreInteractions(service);
    }

    private List<LearnerUpdateStatusResponse.DurationResponse> restart() {
        return restarts.getNewDurationForAssessment(Optional.of(attempt), attempt.getRegistration().getAssessment(), PAPER);
    }
}

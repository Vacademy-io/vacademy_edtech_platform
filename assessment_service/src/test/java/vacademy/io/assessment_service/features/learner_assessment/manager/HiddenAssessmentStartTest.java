package vacademy.io.assessment_service.features.learner_assessment.manager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentRepository;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.learner_assessment.dto.StartAssessmentRequest;
import vacademy.io.assessment_service.features.learner_assessment.service.UserRegistrationService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.student.dto.BasicParticipantDTO;

import java.util.Date;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** A test hidden from learners cannot be opened or started; a learner mid-test is not cut off. */
class HiddenAssessmentStartTest {

    private LearnerAssessmentAttemptStartManager manager;
    private AssessmentRepository assessments;
    private StudentAttemptRepository attempts;
    private UserRegistrationService registrations;
    private final CustomUserDetails learner = mock(CustomUserDetails.class);

    @BeforeEach
    void setUp() {
        manager = new LearnerAssessmentAttemptStartManager();
        assessments = mock(AssessmentRepository.class);
        attempts = mock(StudentAttemptRepository.class);
        registrations = mock(UserRegistrationService.class);
        manager.assessmentRepository = assessments;
        manager.studentAttemptRepository = attempts;
        manager.userRegistrationService = registrations;
        when(learner.getUserId()).thenReturn("u1");
    }

    private Assessment assessment(String status) {
        Assessment a = new Assessment();
        a.setId("a1");
        a.setStatus(status);
        return a;
    }

    private StudentAttempt attempt(String attemptStatus, String assessmentStatus) {
        AssessmentUserRegistration registration = new AssessmentUserRegistration();
        registration.setId("r1");
        registration.setUserId("u1");
        registration.setAssessment(assessment(assessmentStatus));
        StudentAttempt attempt = new StudentAttempt();
        attempt.setId("t1");
        attempt.setStatus(attemptStatus);
        attempt.setMaxTime(60);
        attempt.setStartTime(new Date());
        attempt.setRegistration(registration);
        when(attempts.findById("t1")).thenReturn(Optional.of(attempt));
        return attempt;
    }

    private StartAssessmentRequest start() {
        StartAssessmentRequest request = new StartAssessmentRequest();
        request.setAttemptId("t1");
        return request;
    }

    @Test
    void a_hidden_test_cannot_be_opened() {
        when(assessments.findByAssessmentIdAndInstituteId("a1", "inst-1"))
                .thenReturn(Optional.of(assessment("HIDDEN")));

        assertThatThrownBy(() -> manager.startAssessmentPreview(learner, "a1", "inst-1", "b1",
                new BasicParticipantDTO(), null))
                .isInstanceOf(VacademyException.class)
                .hasMessageContaining("not available");
        verifyNoInteractions(registrations);
    }

    @Test
    void a_preview_left_open_cannot_be_started_once_the_test_is_hidden() {
        StudentAttempt attempt = attempt("PREVIEW", "HIDDEN");

        assertThatThrownBy(() -> manager.startAssessment(learner, start()))
                .isInstanceOf(VacademyException.class)
                .hasMessageContaining("not available");
        assertThat(attempt.getStatus()).isEqualTo("PREVIEW");
        verify(attempts, never()).save(any());
    }

    @Test
    void a_learner_already_in_the_test_is_not_cut_off() {
        attempt("LIVE", "HIDDEN");

        assertThat(manager.startAssessment(learner, start()).getBody().getAttemptId()).isEqualTo("t1");
    }
}

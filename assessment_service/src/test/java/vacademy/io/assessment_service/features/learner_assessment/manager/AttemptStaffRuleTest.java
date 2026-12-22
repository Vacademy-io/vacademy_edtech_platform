package vacademy.io.assessment_service.features.learner_assessment.manager;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.Arrays;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AttemptStaffRuleTest {

    private static CustomUserDetails user(String id, boolean root, String... roles) {
        CustomUserDetails user = mock(CustomUserDetails.class);
        when(user.getUserId()).thenReturn(id);
        when(user.isRootUser()).thenReturn(root);
        doReturn(Arrays.stream(roles).map(SimpleGrantedAuthority::new).collect(Collectors.toList()))
                .when(user).getAuthorities();
        return user;
    }

    private static void act(CustomUserDetails caller) {
        AssessmentUserRegistration registration = mock(AssessmentUserRegistration.class);
        when(registration.getUserId()).thenReturn("owner");
        StudentAttempt attempt = mock(StudentAttempt.class);
        when(attempt.getRegistration()).thenReturn(registration);
        LearnerAssessmentAttemptStatusManager.assertOwnershipOrStaff(attempt, caller, "test");
    }

    @Test
    void aManualSubmitIsRefusedForSomeoneElsesAttempt() {
        AssessmentUserRegistration registration = mock(AssessmentUserRegistration.class);
        when(registration.getUserId()).thenReturn("owner");
        StudentAttempt attempt = mock(StudentAttempt.class);
        when(attempt.getRegistration()).thenReturn(registration);
        LearnerAssessmentManualStatusManager manager = new LearnerAssessmentManualStatusManager();
        manager.studentAttemptService = mock(
                vacademy.io.assessment_service.features.assessment.service.StudentAttemptService.class);
        when(manager.studentAttemptService.getStudentAttemptById("a")).thenReturn(java.util.Optional.of(attempt));
        assertThrows(ForbiddenException.class,
                () -> manager.submitManualAssessment(user("other", true, "STUDENT"), "x", "a", null, "i"));
    }

    @Test
    void aRestartIsRefusedForSomeoneElsesAttempt() {
        vacademy.io.assessment_service.features.assessment.entity.Assessment assessment = mock(
                vacademy.io.assessment_service.features.assessment.entity.Assessment.class);
        when(assessment.getId()).thenReturn("x");
        AssessmentUserRegistration registration = mock(AssessmentUserRegistration.class);
        when(registration.getUserId()).thenReturn("owner");
        when(registration.getAssessment()).thenReturn(assessment);
        StudentAttempt attempt = mock(StudentAttempt.class);
        when(attempt.getRegistration()).thenReturn(registration);
        LearnerAssessmentAttemptStatusManager manager = new LearnerAssessmentAttemptStatusManager();
        manager.studentAttemptRepository = mock(
                vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository.class);
        when(manager.studentAttemptRepository.findById("a")).thenReturn(java.util.Optional.of(attempt));
        manager.restartAssessmentService = mock(
                vacademy.io.assessment_service.features.learner_assessment.service.RestartAssessmentService.class);
        vacademy.io.assessment_service.features.learner_assessment.dto.AssessmentAttemptUpdateRequest request = mock(
                vacademy.io.assessment_service.features.learner_assessment.dto.AssessmentAttemptUpdateRequest.class);

        assertThrows(ForbiddenException.class,
                () -> manager.restartAssessment(user("other", true, "STUDENT"), "x", "a", request));
        org.mockito.Mockito.verifyNoInteractions(manager.restartAssessmentService);
    }

    @Test
    void aLearnerWithTheRootFlagCannotActOnAnotherLearnersAttempt() {
        assertThrows(ForbiddenException.class, () -> act(user("other", true, "STUDENT")));
        assertThrows(ForbiddenException.class, () -> act(user("other", true)));
        assertThrows(ForbiddenException.class, () -> act(user("other", true, "PARENT")));
    }

    @Test
    void theOwnerAndInstituteStaffStillCan() {
        assertDoesNotThrow(() -> act(user("owner", false, "STUDENT")));
        for (String role : new String[]{"ADMIN", "TEACHER", "EVALUATOR", "CREATOR", "MENTOR", "Exam Coordinator"}) {
            assertDoesNotThrow(() -> act(user("staff", true, role)), role);
        }
        assertDoesNotThrow(() -> act(user("staff", false, "STUDENT", "ADMIN")));
    }
}

package vacademy.io.admin_core_service.features.onboarding.exam;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepInstanceStatus;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingStepInstanceService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OnboardingExamStepTest {

    private static final String ONLINE = "{\"mode\":\"ONLINE\",\"assessment_id\":\"a1\",\"pass_percent\":40}";
    private static final String IN_PERSON = "{\"mode\":\"IN_PERSON\",\"pass_percent\":50,\"max_marks\":80}";

    private final ExamAssessmentClient client = mock(ExamAssessmentClient.class);
    private final AuthService auth = mock(AuthService.class);
    private final OnboardingStepInstanceRepository stepInstances = mock(OnboardingStepInstanceRepository.class);
    private final OnboardingInstanceRepository instances = mock(OnboardingInstanceRepository.class);
    private final OnboardingStepRepository steps = mock(OnboardingStepRepository.class);
    private final OnboardingStepInstanceService engine = mock(OnboardingStepInstanceService.class);
    private final OnboardingExamService service = new OnboardingExamService(client, auth, stepInstances, instances, steps,
            engine, mock(PlatformTransactionManager.class));
    private final ExamStepTypeHandler handler = new ExamStepTypeHandler(e -> { });

    private final OnboardingStep step = OnboardingStep.builder().id("st").stepName("Entrance test").stepType("EXAM").build();
    private final OnboardingStepInstance si = OnboardingStepInstance.builder().id("si").stepId("st")
            .onboardingInstanceId("in").status("IN_PROGRESS").enteredAt(new Date()).build();

    @BeforeEach
    void setUp() throws Exception {
        UserDTO person = new UserDTO();
        person.setId("u1");
        when(stepInstances.findById("si")).thenReturn(Optional.of(si));
        when(stepInstances.findByIdForUpdate("si")).thenReturn(Optional.of(si));
        when(steps.findById("st")).thenReturn(Optional.of(step));
        when(instances.findById("in")).thenReturn(Optional.of(
                OnboardingInstance.builder().id("in").instituteId("i").subjectUserId("u1").build()));
        when(auth.getUsersFromAuthServiceByUserIds(any())).thenReturn(List.of(person));
        when(client.register(any(), eq("a1"), any(), any())).thenReturn(new ExamAssessmentClient.Registered("Maths", null, null));
    }

    private void result(double percent, long finals, long held) throws Exception {
        when(client.scores(eq("a1"), any())).thenReturn(Map.of("u1",
                new ExamAssessmentClient.Score(percent, 100.0, percent, finals, held)));
    }

    private String state() {
        return service.view("si", true, true).getState();
    }

    @Test
    void aPassingResultFinishesTheStepAndALowerOneWaitsForStaff() throws Exception {
        step.setStepTypeConfig(ONLINE);
        result(30, 1, 0);
        service.refresh("si");
        assertEquals("BELOW_PASS", state());
        verify(engine, never()).completeStep(any(), any(), any(), any());

        result(40, 2, 0);
        service.refresh("si");
        assertEquals("PASSED", state());
        verify(engine).completeStep("si", Map.of(), "ADMIN", OnboardingStepInstanceService.AUTO_COMPLETE_ACTOR);
        verify(client, times(1)).register(any(), any(), any(), any());
    }

    @Test
    void theFamilyIsNotToldHereThatTheResultWasTooLow() throws Exception {
        step.setStepTypeConfig(ONLINE);
        result(20, 1, 0);
        service.refresh("si");
        assertEquals("BELOW_PASS", service.view("si", true, true).getState());
        assertEquals("MARKING", service.view("si", false, true).getState());
    }

    @Test
    void anAttemptStillBeingMarkedIsNotAFailure() throws Exception {
        step.setStepTypeConfig(ONLINE);
        result(0, 0, 1);
        service.refresh("si");
        assertEquals("MARKING", state());
        assertFalse(handler.awaitsLearner(si, step));
    }

    @Test
    void anotherAttemptPutsItBackWithTheLearnerUntilTheyTakeIt() throws Exception {
        step.setStepTypeConfig(ONLINE);
        result(30, 1, 0);
        service.refresh("si");
        service.giveAnotherAttempt("si");
        verify(client).grantAttempt("i", "a1", "u1");
        assertEquals("NOT_TAKEN", state());
        assertTrue(handler.awaitsLearner(si, step));
        service.refresh("si");
        assertEquals("NOT_TAKEN", state());
        result(35, 2, 0);
        service.refresh("si");
        assertEquals("BELOW_PASS", state());
    }

    @Test
    void aFailedRegistrationIsShownToStaffAndTriedAgain() throws Exception {
        step.setStepTypeConfig(ONLINE);
        when(client.register(any(), any(), any(), any())).thenThrow(new IllegalStateException("down"))
                .thenReturn(new ExamAssessmentClient.Registered("Maths", null, null));
        service.refresh("si");
        assertEquals("PREPARING", state());
        assertEquals(Boolean.TRUE, service.view("si", true, true).getRegistrationFailed());
        assertNull(service.view("si", false, true).getRegistrationFailed());
        result(0, 0, 0);
        service.refresh("si");
        assertEquals("NOT_TAKEN", state());
        assertNull(service.view("si", true, true).getRegistrationFailed());
    }

    @Test
    void anotherAssessmentOnTheStepStartsOver() throws Exception {
        step.setStepTypeConfig(ONLINE);
        result(30, 1, 0);
        service.refresh("si");
        step.setStepTypeConfig(ONLINE.replace("a1", "a2"));
        assertEquals("PREPARING", state());
    }

    @Test
    void marksAreEnteredByHandForAnExamInPersonAndHiddenFromTheLearner() {
        step.setStepTypeConfig(IN_PERSON);
        assertThrows(InvalidRequestException.class, () -> service.recordMarks("si", new ExamMarksRequest(81.0, null), "staff"));
        assertThrows(InvalidRequestException.class, () -> service.recordMarks("si", new ExamMarksRequest(Double.NaN, null), "staff"));
        service.recordMarks("si", new ExamMarksRequest(39.0, null), "staff");
        assertEquals("BELOW_PASS", state());
        assertEquals(48.8, service.view("si", true, true).getPercent());
        assertNull(service.view("si", false, true).getMarks());
        service.recordMarks("si", new ExamMarksRequest(40.0, null), "staff");
        verify(engine).completeStep(eq("si"), any(), eq("ADMIN"), eq("staff"));
    }

    @Test
    void lettingSomeoneThroughNeedsAReasonAndStaff() {
        step.setStepTypeConfig(IN_PERSON);
        assertThrows(InvalidRequestException.class, () -> handler.onSubmit(si, step, Map.of(), "ADMIN", "s", true));
        assertThrows(InvalidRequestException.class, () -> handler.onSubmit(si, step, Map.of("let_through", true), "ADMIN", "s", true));
        assertThrows(ForbiddenException.class, () -> handler.onSubmit(si, step,
                Map.of("let_through", true, "reason", "x"), "STUDENT", "u1", true));
        assertEquals(OnboardingStepInstanceStatus.COMPLETED, handler.onSubmit(si, step,
                Map.of("let_through", true, "reason", "Sports quota"), "ADMIN", "s", true));
        assertEquals("LET_THROUGH", state());
    }

    @Test
    void aFinishedStepIsLeftAlone() {
        step.setStepTypeConfig(ONLINE);
        si.setStatus("SKIPPED");
        service.refresh("si");
        verifyNoInteractions(client);
        assertThrows(InvalidRequestException.class, () -> service.recordMarks("si", new ExamMarksRequest(1.0, 2.0), "s"));
    }

    @Test
    void configMustNameAnAssessmentAndASanePassMark() {
        assertThrows(InvalidRequestException.class, () -> ExamStepConfig.requireValid(Map.of()));
        assertThrows(InvalidRequestException.class, () -> ExamStepConfig.requireValid(Map.of("mode", "ONLINE")));
        assertThrows(InvalidRequestException.class, () -> ExamStepConfig.requireValid(Map.of("mode", "IN_PERSON", "pass_percent", 101)));
        assertDoesNotThrow(() -> ExamStepConfig.requireValid(Map.of("mode", "IN_PERSON")));
    }
}

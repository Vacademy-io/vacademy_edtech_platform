package vacademy.io.admin_core_service.features.onboarding;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingFlow;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingFlowRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingInstanceService;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingStepInstanceService;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingTriggerContextBuilder;
import vacademy.io.common.exceptions.ResourceNotFoundException;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class OnboardingStartRulesTest {

    private final OnboardingInstanceRepository runs = Mockito.mock(OnboardingInstanceRepository.class);
    private final OnboardingStepRepository steps = Mockito.mock(OnboardingStepRepository.class);
    private final OnboardingFlowRepository flows = Mockito.mock(OnboardingFlowRepository.class);
    private final OnboardingInstanceService service = new OnboardingInstanceService(runs, steps, flows,
            Mockito.mock(OnboardingStepInstanceService.class), Mockito.mock(OnboardingTriggerContextBuilder.class),
            Mockito.mock(AuthService.class), Mockito.mock(org.springframework.context.ApplicationEventPublisher.class));

    @BeforeEach
    void setUp() {
        when(runs.save(any())).thenAnswer(i -> i.getArgument(0));
        when(steps.findFirstByFlowIdAndStatusOrderByStepOrderAsc("f", "ACTIVE"))
                .thenReturn(Optional.of(OnboardingStep.builder().id("s").build()));
        flow("ACTIVE");
    }

    private void flow(String status) {
        when(flows.findById("f")).thenReturn(Optional.of(
                OnboardingFlow.builder().id("f").instituteId("inst").status(status).build()));
    }

    private void existing(String status, String cause, Instant completedAt) {
        when(runs.findRuns("f", "u")).thenReturn(List.of(OnboardingInstance.builder().status(status)
                .sourceEventId(cause).completedAt(completedAt == null ? null : Date.from(completedAt)).build()));
    }

    @Test
    void manualStartNeedsALiveFlowOfThisInstituteWithAStep() {
        assertEquals("MANUAL", service.startManually("f", "u", "inst", "staff").getStartedBy());
        assertThrows(ResourceNotFoundException.class, () -> service.startManually("f", "u", "other", "staff"));
        flow("DRAFT");
        assertThrows(VacademyException.class, () -> service.startManually("f", "u", "inst", "staff"));
        flow("ACTIVE");
        when(steps.findFirstByFlowIdAndStatusOrderByStepOrderAsc("f", "ACTIVE")).thenReturn(Optional.empty());
        assertThrows(VacademyException.class, () -> service.startManually("f", "u", "inst", "staff"));
        assertTrue(service.autoStart("f", "u", "inst", "ENROLLED", "b1").isEmpty());
    }

    @Test
    void manualStartIsRefusedWhileARunIsOpenButAllowedAfterIt() {
        existing("IN_PROGRESS", null, null);
        assertThrows(VacademyException.class, () -> service.startManually("f", "u", "inst", "staff"));
        existing("COMPLETED", null, Instant.now());
        assertEquals("MANUAL", service.startManually("f", "u", "inst", "staff").getStartedBy());
    }

    @Test
    void theSameCauseNeverStartsTwiceButNextYearsBatchDoes() {
        Instant lastYear = Instant.now().minus(Duration.ofDays(365));
        existing("COMPLETED", "batch-2025", lastYear);
        assertTrue(service.autoStart("f", "u", "inst", "ENROLLED", "batch-2025").isEmpty());
        OnboardingInstance next = service.autoStart("f", "u", "inst", "ENROLLED", "batch-2026").orElseThrow();
        assertEquals("AUTO", next.getStartedBy());
        assertEquals("batch-2026", next.getSourceEventId());
    }

    @Test
    void aFlowWhoseLastStepEnrolsDoesNotRestartItself() {
        existing("COMPLETED", null, Instant.now().minus(Duration.ofMinutes(1)));
        assertTrue(service.autoStart("f", "u", "inst", "ENROLLED", "b1").isEmpty());
        existing("IN_PROGRESS", null, null);
        assertTrue(service.autoStart("f", "u", "inst", "ENROLLED", "b1").isEmpty());
    }
}

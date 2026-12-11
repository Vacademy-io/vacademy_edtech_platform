package vacademy.io.admin_core_service.features.onboarding.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.owner.OnboardingStepOwners;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.admin_core_service.features.onboarding.steptype.OnboardingStepTypeHandler;
import vacademy.io.admin_core_service.features.onboarding.steptype.OnboardingStepTypeHandlerRegistry;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.Date;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OnboardingStopAndAssignTest {

    @Mock private OnboardingStepInstanceRepository stepInstances;
    @Mock private OnboardingInstanceRepository instances;
    @Mock private OnboardingStepRepository steps;
    @Mock private OnboardingStepTypeHandlerRegistry registry;
    @Mock private OnboardingStepTypeHandler handler;
    @Mock private OnboardingStepOwners owners;
    @InjectMocks private OnboardingStepInstanceService service;

    private final OnboardingStep step = OnboardingStep.builder().id("st").stepType("INTERVIEW").build();
    private final OnboardingInstance instance = OnboardingInstance.builder().id("in").status("IN_PROGRESS").currentStepId("st").build();
    private final OnboardingStepInstance si = OnboardingStepInstance.builder().id("si").stepId("st")
            .onboardingInstanceId("in").status("IN_PROGRESS").build();

    @BeforeEach
    void setUp() {
        lenient().when(stepInstances.findByIdForUpdate("si")).thenReturn(Optional.of(si));
        lenient().when(stepInstances.save(any())).thenAnswer(c -> c.getArgument(0));
        lenient().when(steps.findById("st")).thenReturn(Optional.of(step));
        lenient().when(instances.findById("in")).thenReturn(Optional.of(instance));
        lenient().when(registry.getHandler("INTERVIEW")).thenReturn(handler);
    }

    @Test
    void stoppingEndsTheRunWithoutOpeningAnotherStep() {
        assertThrows(InvalidRequestException.class, () -> service.stop("si", "  ", "s"));
        service.stop("si", "Not selected", "s");
        assertEquals("SKIPPED", si.getStatus());
        assertEquals("CANCELLED", instance.getStatus());
        assertEquals("Not selected", instance.getStopReason());
        assertNull(instance.getCurrentStepId());
        verify(handler).onSkip(si, step, "Not selected", "s");
        verify(steps, never()).findFirstByFlowIdAndStatusAndStepOrderGreaterThanOrderByStepOrderAsc(any(), any(), any());
        assertThrows(InvalidRequestException.class, () -> service.stop("si", "again", "s"));
    }

    @Test
    void theNewOwnerIsToldOnlyWhenItChangesHands() {
        Date due = new Date();
        service.assign("si", "asha", due, "s");
        assertEquals("asha", si.getOwnerUserId());
        service.assign("si", "asha", null, "s");
        assertNull(si.getDueAt());
        verify(owners, times(1)).announce(si, "s");
    }
}

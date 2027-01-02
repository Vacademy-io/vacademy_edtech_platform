package vacademy.io.admin_core_service.features.applications.step;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import vacademy.io.admin_core_service.features.applications.service.EnrolService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingRoleKey;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepInstanceStatus;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingStepInstanceService;

import java.util.Map;

/** Enrols by itself when there is exactly one batch the person can go in; otherwise the step waits for staff. */
@Slf4j
@Component
@RequiredArgsConstructor
public class AutoEnroller {

    private final OnboardingStepInstanceService steps;
    private final EnrolService enrolService;

    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(EnrolStepEntered event) {
        try {
            OnboardingStepInstance stepInstance = steps.getStepInstance(event.stepInstanceId());
            if (!OnboardingStepInstanceStatus.IN_PROGRESS.name().equals(stepInstance.getStatus())
                    || !EnrolService.isAutomatic(steps.getStepDefinition(stepInstance))) {
                return;
            }
            enrolService.onlyBatch(stepInstance).ifPresent(batchId -> steps.completeStep(stepInstance.getId(),
                    Map.of(EnrolStepTypeHandler.BATCH, batchId), OnboardingRoleKey.ADMIN.name(), OnboardingStepInstanceService.AUTO_COMPLETE_ACTOR));
        } catch (Exception e) {
            log.warn("applications.auto_enrol_failed stepInstanceId={}: {}", event.stepInstanceId(), e.getMessage());
        }
    }
}

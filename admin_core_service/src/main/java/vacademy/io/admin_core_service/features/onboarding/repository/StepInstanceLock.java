package vacademy.io.admin_core_service.features.onboarding.repository;

import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;

import java.util.Optional;

public interface StepInstanceLock {

    /**
     * One transaction at a time decides what happens to an open step (raise a fee, record a
     * result, finish it). Returns the row as it is now, also when this request read it earlier.
     */
    Optional<OnboardingStepInstance> findByIdForUpdate(String id);
}

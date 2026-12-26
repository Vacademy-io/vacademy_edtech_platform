package vacademy.io.admin_core_service.features.onboarding.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;

import java.util.Optional;

/**
 * A locking query alone is not enough: the session stays open for the whole web request, so it
 * would lock the row and still hand back the copy read before another transaction changed it.
 */
class StepInstanceLockImpl implements StepInstanceLock {

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public Optional<OnboardingStepInstance> findByIdForUpdate(String id) {
        OnboardingStepInstance stepInstance = entityManager.find(OnboardingStepInstance.class, id);
        if (stepInstance == null) return Optional.empty();
        entityManager.flush();
        entityManager.refresh(stepInstance, LockModeType.PESSIMISTIC_WRITE);
        return Optional.of(stepInstance);
    }
}

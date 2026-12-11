package vacademy.io.admin_core_service.features.onboarding.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;

import java.util.List;
import java.util.Optional;

public interface OnboardingStepInstanceRepository extends JpaRepository<OnboardingStepInstance, String> {
    /** In the flow's own order; without it the database returns whichever row changed last at the end. */
    @Query("""
            SELECT si FROM OnboardingStepInstance si
              LEFT JOIN OnboardingStep st ON st.id = si.stepId
             WHERE si.onboardingInstanceId = :onboardingInstanceId
             ORDER BY st.stepOrder, si.enteredAt, si.id
            """)
    List<OnboardingStepInstance> findByOnboardingInstanceId(@Param("onboardingInstanceId") String onboardingInstanceId);

    Optional<OnboardingStepInstance> findByOnboardingInstanceIdAndStepId(String onboardingInstanceId, String stepId);

    /** One transaction at a time decides what happens to an open step (raise a fee, finish it). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM OnboardingStepInstance s WHERE s.id = :id")
    Optional<OnboardingStepInstance> findByIdForUpdate(@Param("id") String id);

    /**
     * Open payment steps the normal signals missed: no fee raised yet, or paid but not finished
     * (a restart between the payment and the signal). Both are normally empty.
     */
    @Query(value = """
            SELECT si.id
              FROM onboarding_step_instance si
              JOIN onboarding_step s ON s.id = si.step_id AND s.step_type = 'PAYMENT'
              LEFT JOIN one_off_due d ON d.source_type = 'ONBOARDING_STEP' AND d.source_id = si.id
              LEFT JOIN invoice i ON i.id = d.invoice_id
             WHERE si.status = 'IN_PROGRESS'
               AND si.entered_at < now() - interval '2 minutes'
               AND (d.id IS NULL OR i.status = 'PAID')
             GROUP BY si.id
             LIMIT 200
            """, nativeQuery = true)
    List<String> findPaymentStepsToRefresh();
}

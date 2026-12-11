package vacademy.io.admin_core_service.features.onboarding.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Optional;

public interface OnboardingStepInstanceRepository extends JpaRepository<OnboardingStepInstance, String>, StepInstanceLock {
    /** In the flow's own order; without it the database returns whichever row changed last at the end. */
    @Query("""
            SELECT si FROM OnboardingStepInstance si
              LEFT JOIN OnboardingStep st ON st.id = si.stepId
             WHERE si.onboardingInstanceId = :onboardingInstanceId
             ORDER BY st.stepOrder, si.enteredAt, si.id
            """)
    List<OnboardingStepInstance> findByOnboardingInstanceId(@Param("onboardingInstanceId") String onboardingInstanceId);

    Optional<OnboardingStepInstance> findByOnboardingInstanceIdAndStepId(String onboardingInstanceId, String stepId);

    /** Open steps of one type on runs that are still going, reached after the cutoff. */
    @Query("""
            SELECT si FROM OnboardingStepInstance si
              JOIN OnboardingStep st ON st.id = si.stepId
              JOIN OnboardingInstance i ON i.id = si.onboardingInstanceId
             WHERE st.stepType = :stepType AND si.status = 'IN_PROGRESS' AND i.status = 'IN_PROGRESS'
               AND si.enteredAt > :since
             ORDER BY si.enteredAt
            """)
    List<OnboardingStepInstance> findOpenOfType(@Param("stepType") String stepType, @Param("since") Date since);

    /**
     * What is waiting in an institute, the most overdue first. Somebody who is not an admin sees
     * what is theirs and the steps their role was given; stepIds must not be empty.
     */
    @Query("""
            SELECT si FROM OnboardingStepInstance si
              JOIN OnboardingInstance i ON i.id = si.onboardingInstanceId
             WHERE i.instituteId = :instituteId AND i.status = 'IN_PROGRESS' AND si.status = 'IN_PROGRESS'
               AND (:everything = TRUE OR si.ownerUserId = :userId OR si.stepId IN :stepIds)
               AND (:scope = 'ALL' OR (:scope = 'MINE' AND si.ownerUserId = :userId)
                    OR (:scope = 'NO_OWNER' AND si.ownerUserId IS NULL)
                    OR (:scope = 'OVERDUE' AND si.dueAt < :now))
               AND (:flowId IS NULL OR i.flowId = :flowId)
             ORDER BY si.dueAt ASC NULLS LAST, si.enteredAt ASC, si.id
            """)
    Page<OnboardingStepInstance> findWaiting(@Param("instituteId") String instituteId, @Param("everything") boolean everything,
                                             @Param("userId") String userId, @Param("stepIds") Collection<String> stepIds,
                                             @Param("scope") String scope, @Param("now") Date now,
                                             @Param("flowId") String flowId, Pageable pageable);

    /** [all, mine, no owner, overdue], with the same rule for who sees what. */
    @Query("""
            SELECT COUNT(si), SUM(CASE WHEN si.ownerUserId = :userId THEN 1 ELSE 0 END),
                   SUM(CASE WHEN si.ownerUserId IS NULL THEN 1 ELSE 0 END),
                   SUM(CASE WHEN si.dueAt < :now THEN 1 ELSE 0 END)
              FROM OnboardingStepInstance si
              JOIN OnboardingInstance i ON i.id = si.onboardingInstanceId
             WHERE i.instituteId = :instituteId AND i.status = 'IN_PROGRESS' AND si.status = 'IN_PROGRESS'
               AND (:everything = TRUE OR si.ownerUserId = :userId OR si.stepId IN :stepIds)
               AND (:flowId IS NULL OR i.flowId = :flowId)
            """)
    List<Object[]> countWaiting(@Param("instituteId") String instituteId, @Param("everything") boolean everything,
                                @Param("userId") String userId, @Param("stepIds") Collection<String> stepIds,
                                @Param("now") Date now, @Param("flowId") String flowId);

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

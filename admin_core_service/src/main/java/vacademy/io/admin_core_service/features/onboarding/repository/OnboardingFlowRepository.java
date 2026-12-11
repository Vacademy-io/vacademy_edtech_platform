package vacademy.io.admin_core_service.features.onboarding.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingFlow;

import java.util.Date;
import java.util.List;

public interface OnboardingFlowRepository extends JpaRepository<OnboardingFlow, String> {
    List<OnboardingFlow> findByInstituteIdAndStatus(String instituteId, String status);

    List<OnboardingFlow> findByInstituteId(String instituteId);

    /** Live flows that something can start on its own. Read for every enrolment, payment and lead event. */
    @Query("SELECT f FROM OnboardingFlow f WHERE f.instituteId = :instituteId AND f.status = 'ACTIVE' "
            + "AND f.startRule IS NOT NULL")
    List<OnboardingFlow> findAutoStartFlows(@Param("instituteId") String instituteId);

    /** A step edit changes the flow too, so "Updated" has to move with it. */
    @Transactional
    @Modifying
    @Query("UPDATE OnboardingFlow f SET f.updatedAt = :now WHERE f.id = :flowId")
    void touch(@Param("flowId") String flowId, @Param("now") Date now);
}

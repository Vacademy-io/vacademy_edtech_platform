package vacademy.io.admin_core_service.features.site_plan.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.site_plan.entity.SitePlan;

import java.util.List;
import java.util.Optional;

@Repository
public interface SitePlanRepository extends JpaRepository<SitePlan, String> {

    List<SitePlan> findByInstituteIdOrderByCreatedAtAsc(String instituteId);

    Optional<SitePlan> findByIdAndInstituteId(String id, String instituteId);
}

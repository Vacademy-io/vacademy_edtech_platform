package vacademy.io.admin_core_service.features.site_plan.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.site_plan.entity.SitePlanUnit;

import java.util.Collection;
import java.util.List;

@Repository
public interface SitePlanUnitRepository extends JpaRepository<SitePlanUnit, String> {

    List<SitePlanUnit> findBySitePlanIdOrderBySortOrderAsc(String sitePlanId);

    List<SitePlanUnit> findBySitePlanIdAndCodeIn(String sitePlanId, Collection<String> codes);
}

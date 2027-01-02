package vacademy.io.admin_core_service.features.billing_profile.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.billing_profile.entity.BillingProfileCentre;

import java.util.List;

@Repository
public interface BillingProfileCentreRepository extends JpaRepository<BillingProfileCentre, String> {

    List<BillingProfileCentre> findByInstituteId(String instituteId);

    List<BillingProfileCentre> findByBillingProfileId(String billingProfileId);

    void deleteByBillingProfileId(String billingProfileId);
}

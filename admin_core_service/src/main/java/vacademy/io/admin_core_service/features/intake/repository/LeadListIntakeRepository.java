package vacademy.io.admin_core_service.features.intake.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import vacademy.io.admin_core_service.features.intake.entity.LeadListIntake;

public interface LeadListIntakeRepository extends JpaRepository<LeadListIntake, String> {
}

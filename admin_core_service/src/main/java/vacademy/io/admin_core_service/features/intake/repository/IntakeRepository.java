package vacademy.io.admin_core_service.features.intake.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import vacademy.io.admin_core_service.features.intake.entity.Intake;

import java.util.List;

public interface IntakeRepository extends JpaRepository<Intake, String> {
    List<Intake> findByInstituteId(String instituteId);
}

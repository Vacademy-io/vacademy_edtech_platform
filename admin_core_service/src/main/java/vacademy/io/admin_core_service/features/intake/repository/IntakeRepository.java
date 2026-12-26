package vacademy.io.admin_core_service.features.intake.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.intake.entity.Intake;

import java.util.List;

public interface IntakeRepository extends JpaRepository<Intake, String> {
    List<Intake> findByInstituteId(String instituteId);

    List<Intake> findByApplicationFlowIdAndStatus(String applicationFlowId, String status);

    @Query(value = "SELECT EXISTS (SELECT 1 FROM admission_application WHERE intake_id = :intakeId)", nativeQuery = true)
    boolean hasApplications(@Param("intakeId") String intakeId);
}

package vacademy.io.admin_core_service.features.intake.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import vacademy.io.admin_core_service.features.intake.entity.IntakeProgramme;

import java.util.Collection;
import java.util.List;

public interface IntakeProgrammeRepository extends JpaRepository<IntakeProgramme, String> {
    List<IntakeProgramme> findByIntakeIdInOrderByDisplayOrder(Collection<String> intakeIds);

    List<IntakeProgramme> findByIntakeIdAndStatusOrderByDisplayOrder(String intakeId, String status);
}

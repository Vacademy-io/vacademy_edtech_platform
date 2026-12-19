package vacademy.io.admin_core_service.features.applications.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import vacademy.io.admin_core_service.features.applications.entity.ApplicationChoice;

import java.util.Collection;
import java.util.List;

public interface ApplicationChoiceRepository extends JpaRepository<ApplicationChoice, String> {

    List<ApplicationChoice> findByApplicationIdOrderByPreference(String applicationId);

    List<ApplicationChoice> findByProgrammeIdAndApplicationIdIn(String programmeId, Collection<String> applicationIds);
}

package vacademy.io.admin_core_service.features.suborg.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import vacademy.io.admin_core_service.features.suborg.entity.SubOrgPausedRole;

import java.util.Collection;
import java.util.List;

public interface SubOrgPausedRoleRepository extends JpaRepository<SubOrgPausedRole, String> {

    List<SubOrgPausedRole> findByUserIdInAndInstituteIdAndRestoredAtIsNull(
            Collection<String> userIds, String instituteId);
}

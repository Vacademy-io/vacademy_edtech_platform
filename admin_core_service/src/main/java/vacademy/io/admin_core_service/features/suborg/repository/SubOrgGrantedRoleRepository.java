package vacademy.io.admin_core_service.features.suborg.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import vacademy.io.admin_core_service.features.suborg.entity.SubOrgGrantedRole;

import java.util.List;

public interface SubOrgGrantedRoleRepository extends JpaRepository<SubOrgGrantedRole, String> {

    List<SubOrgGrantedRole> findByUserIdAndInstituteId(String userId, String instituteId);
}

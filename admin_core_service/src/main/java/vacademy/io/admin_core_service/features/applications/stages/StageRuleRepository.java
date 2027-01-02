package vacademy.io.admin_core_service.features.applications.stages;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StageRuleRepository extends JpaRepository<StageRule, String> {

    List<StageRule> findByFlowId(String flowId);
}

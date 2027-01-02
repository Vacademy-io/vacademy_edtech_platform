package vacademy.io.admin_core_service.features.applications.messages;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface MessagePlanRepository extends JpaRepository<MessagePlan, String> {

    /** Plans of running processes that send anything. */
    @Query(value = """
            SELECT p.* FROM admission_message_plan p JOIN onboarding_flow f ON f.id = p.flow_id
            WHERE f.status = 'ACTIVE' AND EXISTS (SELECT 1 FROM admission_message m
                  WHERE m.flow_id = p.flow_id AND m.status = 'ACTIVE' AND m.is_on)
            """, nativeQuery = true)
    List<MessagePlan> findSending();
}

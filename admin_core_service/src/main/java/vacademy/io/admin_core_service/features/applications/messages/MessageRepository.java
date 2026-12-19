package vacademy.io.admin_core_service.features.applications.messages;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface MessageRepository extends JpaRepository<Message, String> {

    List<Message> findByFlowIdAndStatusOrderByPosition(String flowId, String status);

    /** The new wording was approved. Nothing happens when it was changed again meanwhile. */
    @Transactional
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Message m SET m.whatsappTemplate = m.whatsappWaiting, m.whatsappWaiting = NULL "
            + "WHERE m.id = :id AND m.whatsappWaiting = :waiting")
    int useApproved(@Param("id") String id, @Param("waiting") String waiting);
}

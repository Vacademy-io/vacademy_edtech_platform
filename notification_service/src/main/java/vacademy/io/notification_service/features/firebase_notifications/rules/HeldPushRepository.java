package vacademy.io.notification_service.features.firebase_notifications.rules;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface HeldPushRepository extends JpaRepository<HeldPush, String> {

    @Query("SELECT h FROM HeldPush h WHERE h.sendAfter <= :now ORDER BY h.instituteId, h.userId, h.useCase, h.createdAt")
    List<HeldPush> findDue(@Param("now") Instant now, Pageable page);

    /** An earlier one of the same kind still waiting: the next joins it instead of waiting longer. */
    Optional<HeldPush> findFirstByInstituteIdAndUserIdAndUseCaseAndSendAfterAfterOrderBySendAfterAsc(
            String instituteId, String userId, String useCase, Instant now);

    /** 1 = this caller took it and must send it; 0 = someone else already did. */
    @Modifying
    @Transactional
    @Query("DELETE FROM HeldPush h WHERE h.id = :id")
    int take(@Param("id") String id);
}

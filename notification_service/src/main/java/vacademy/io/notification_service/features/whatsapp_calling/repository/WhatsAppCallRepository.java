package vacademy.io.notification_service.features.whatsapp_calling.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Pageable;
import vacademy.io.notification_service.features.whatsapp_calling.entity.WhatsAppCall;

import java.sql.Timestamp;
import java.util.List;

public interface WhatsAppCallRepository extends JpaRepository<WhatsAppCall, String> {

    /** A conversation's calls, newest first, for the call lines in the thread. */
    List<WhatsAppCall> findByInstituteIdAndPhoneOrderByCreatedAtDesc(
            String instituteId, String phone, Pageable pageable);

    /** Calls from learners that are still ringing, so the Inbox can offer to pick them up. */
    List<WhatsAppCall> findByInstituteIdAndDirectionAndStatusAndCreatedAtAfterOrderByCreatedAtDesc(
            String instituteId, String direction, String status, Timestamp after);
}

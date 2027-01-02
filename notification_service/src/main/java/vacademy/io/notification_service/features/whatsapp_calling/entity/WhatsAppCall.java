package vacademy.io.notification_service.features.whatsapp_calling.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.sql.Timestamp;

/**
 * One WhatsApp call, in either direction. The id is Meta's own call id, so a retried webhook
 * updates the row it already made.
 */
@Entity
@Table(name = "whatsapp_call")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WhatsAppCall {

    public static final String BUSINESS_INITIATED = "BUSINESS_INITIATED";
    public static final String USER_INITIATED = "USER_INITIATED";

    public static final String INITIATED = "INITIATED";
    public static final String RINGING = "RINGING";
    public static final String ACCEPTED = "ACCEPTED";
    public static final String COMPLETED = "COMPLETED";
    public static final String MISSED = "MISSED";
    public static final String REJECTED = "REJECTED";
    public static final String FAILED = "FAILED";

    @Id
    private String id;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    /** Digits only, with country code, as the Inbox stores a conversation's phone. */
    @Column(name = "phone", nullable = false)
    private String phone;

    @Column(name = "direction", nullable = false, length = 20)
    private String direction;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    /** Staff user who placed (or picked up) the call. */
    @Column(name = "started_by")
    private String startedBy;

    @Column(name = "sdp_offer", columnDefinition = "TEXT")
    private String sdpOffer;

    @Column(name = "sdp_answer", columnDefinition = "TEXT")
    private String sdpAnswer;

    @Column(name = "started_at")
    private Timestamp startedAt;

    @Column(name = "ended_at")
    private Timestamp endedAt;

    @Column(name = "duration_seconds")
    private Integer durationSeconds;

    @Column(name = "error_code", length = 20)
    private String errorCode;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Timestamp createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Timestamp updatedAt;

    public boolean isFinished() {
        return COMPLETED.equals(status) || MISSED.equals(status)
                || REJECTED.equals(status) || FAILED.equals(status);
    }
}

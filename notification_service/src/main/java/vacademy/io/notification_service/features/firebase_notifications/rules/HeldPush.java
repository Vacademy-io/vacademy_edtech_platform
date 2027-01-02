package vacademy.io.notification_service.features.firebase_notifications.rules;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

import java.time.Instant;
import java.util.UUID;

/** A push waiting to go out later. Deleted when it is sent. */
@Entity
@Table(name = "push_held")
@Data
public class HeldPush {

    @Id
    private String id = UUID.randomUUID().toString();

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Column(name = "user_id", nullable = false)
    private String userId;

    /** {@link PushUseCase} name, or OTHER. */
    @Column(name = "use_case", nullable = false, length = 64)
    private String useCase;

    @Column(name = "title", columnDefinition = "TEXT")
    private String title;

    @Column(name = "body", columnDefinition = "TEXT")
    private String body;

    @Column(name = "data", columnDefinition = "TEXT")
    private String data;

    @Column(name = "send_after", nullable = false)
    private Instant sendAfter;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
}

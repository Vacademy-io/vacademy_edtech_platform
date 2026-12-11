package vacademy.io.admin_core_service.features.live_session.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

import java.time.Instant;

/**
 * One arrival at or departure from a class. Append-only: rows are written through
 * {@code ClassCheckinEventRepository.insertIfNew} and never changed.
 */
@Entity
@Immutable
@Table(name = "class_checkin_event")
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ClassCheckinEvent {

    @Id
    @Column(name = "id")
    private String id;

    @Column(name = "institute_id")
    private String instituteId;

    @Column(name = "user_id")
    private String userId;

    @Column(name = "person_type")
    private String personType;

    @Column(name = "source")
    private String source;

    @Column(name = "device_id")
    private String deviceId;

    @Column(name = "direction")
    private String direction;

    @Column(name = "occurred_at")
    private Instant occurredAt;

    @Column(name = "received_at")
    private Instant receivedAt;

    @Column(name = "external_event_id")
    private String externalEventId;

    @Column(name = "session_id")
    private String sessionId;

    @Column(name = "schedule_id")
    private String scheduleId;
}

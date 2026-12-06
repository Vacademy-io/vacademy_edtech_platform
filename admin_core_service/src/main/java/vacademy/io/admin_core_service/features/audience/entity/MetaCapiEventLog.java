package vacademy.io.admin_core_service.features.audience.entity;

import jakarta.persistence.*;
import lombok.*;

import java.sql.Timestamp;

/**
 * One lead stage sent (or attempted) to the Meta Conversions API (V795). Unique on
 * (audience_response_id, event_name), so each stage reaches Meta at most once per lead.
 * Rows are written only by the native upsert in MetaCapiEventLogRepository. This entity
 * exists for reading them (the connector card log).
 */
@Entity
@Table(name = "meta_capi_event_log")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MetaCapiEventLog {

    public static final String STATUS_SENT = "SENT";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_SKIPPED = "SKIPPED";

    public static final String MATCH_LEAD_ID = "LEAD_ID";
    public static final String MATCH_EMAIL_PHONE = "EMAIL_PHONE";
    public static final String MATCH_NONE = "NONE";

    @Id
    @Column(name = "id", nullable = false, unique = true)
    private String id;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Column(name = "connector_id", nullable = false)
    private String connectorId;

    @Column(name = "audience_response_id", nullable = false)
    private String audienceResponseId;

    /** Null for the synthetic initial stage, which has no history row. */
    @Column(name = "lead_status_history_id")
    private String leadStatusHistoryId;

    @Column(name = "event_name", nullable = false)
    private String eventName;

    @Column(name = "event_time", nullable = false)
    private Timestamp eventTime;

    /** LEAD_ID / EMAIL_PHONE / NONE */
    @Column(name = "match_key", nullable = false, length = 20)
    private String matchKey;

    /** SENT / FAILED / SKIPPED */
    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "attempts", nullable = false)
    private Integer attempts;

    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    @Column(name = "fbtrace_id", length = 100)
    private String fbtraceId;

    @Column(name = "created_at", insertable = false, updatable = false)
    private Timestamp createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private Timestamp updatedAt;

    @Column(name = "sent_at")
    private Timestamp sentAt;
}

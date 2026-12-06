package vacademy.io.admin_core_service.features.audience.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * Meta Conversions API settings of one institute (V795). One dataset and token cover
 * every Meta lead form of the institute, including forms connected later. A form can be
 * left out with form_webhook_connector.capi_excluded.
 *
 * <p>Rows are written only by the native statements in MetaCapiConfigRepository, so the
 * admin save and the sender's status updates each touch only their own columns. This
 * entity exists for reading.
 */
@Entity
@Table(name = "meta_capi_config")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MetaCapiConfig {

    @Id
    @Column(name = "id", nullable = false, unique = true)
    private String id;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    /** Admin switch: send lead stages to Meta. */
    @Column(name = "enabled", nullable = false)
    private Boolean enabled;

    /** Meta dataset id (Events Manager, also called Pixel id). Digits only. */
    @Column(name = "dataset_id", length = 64)
    private String datasetId;

    /** Dataset access token from Events Manager, AES-256-GCM encrypted. Never returned by any API. */
    @Column(name = "access_token_enc", columnDefinition = "TEXT")
    private String accessTokenEnc;

    /** JSON: {"excluded_status_keys":["DUPLICATE"]}. Null = send every status. */
    @Column(name = "stage_config_json", columnDefinition = "TEXT")
    private String stageConfigJson;

    /** ACTIVE / TOKEN_INVALID / DISABLED. Null until configured. */
    @Column(name = "status", length = 30)
    private String status;

    @Column(name = "status_detail", columnDefinition = "TEXT")
    private String statusDetail;

    /** When sending was last switched on. */
    @Column(name = "enabled_at")
    private LocalDateTime enabledAt;

    /** Last time Meta accepted at least one event. */
    @Column(name = "last_sent_at")
    private LocalDateTime lastSentAt;

    @Column(name = "created_at", insertable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private LocalDateTime updatedAt;
}

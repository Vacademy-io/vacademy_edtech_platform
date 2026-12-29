package vacademy.io.admin_core_service.features.slide.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.sql.Timestamp;

/**
 * One website visit's answers to a SCORM package shown by a scormViewer section with
 * saveResponses on. Written only through {@code ScormPageResponseRepository#upsert}; see
 * V877__Scorm_page_response.sql.
 */
@Entity
@Getter
@Setter
@Table(name = "scorm_page_response")
public class ScormPageResponse {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Column(name = "catalogue_id", nullable = false)
    private String catalogueId;

    @Column(name = "launch_url", nullable = false, columnDefinition = "TEXT")
    private String launchUrl;

    @Column(name = "completion_status")
    private String completionStatus;

    @Column(name = "success_status")
    private String successStatus;

    @Column(name = "score_raw")
    private Double scoreRaw;

    @Column(name = "cmi_json", columnDefinition = "jsonb")
    @JdbcTypeCode(SqlTypes.JSON)
    private String cmiJson;

    @Column(name = "created_at", insertable = false, updatable = false)
    private Timestamp createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private Timestamp updatedAt;
}

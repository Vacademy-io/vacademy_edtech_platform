package vacademy.io.admin_core_service.features.learner_reports.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;

/** One AI analysis run of a batch report; see V810. */
@Entity
@Table(name = "batch_report_ai")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BatchReportAi {

    public static final String PROCESSING = "PROCESSING";
    public static final String COMPLETED = "COMPLETED";
    public static final String FAILED = "FAILED";

    @Id
    @Column(name = "id", length = 36)
    private String id;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Column(name = "scope_key", nullable = false, length = 64)
    private String scopeKey;

    /** As scopeKey without the dates. */
    @Column(name = "group_key", nullable = false, length = 64)
    private String groupKey;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    /** A {@code BatchReportAiContent} as JSON once completed. */
    @Column(name = "content_json", columnDefinition = "TEXT")
    private String contentJson;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(name = "created_by")
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}

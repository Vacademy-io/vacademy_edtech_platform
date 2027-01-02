package vacademy.io.admin_core_service.features.onboarding.documents;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import org.hibernate.annotations.DynamicUpdate;

import java.time.LocalDateTime;

/** One hand-in of one paper, possibly several files (both sides of a card, pages of a form). */
@Entity
@Table(name = "onboarding_step_document")
@Getter
@Setter
@NoArgsConstructor
// Reading finishes in the background while staff may be approving: each writes only its own columns.
@DynamicUpdate
public class OnboardingStepDocument {

    public static final String IN_REVIEW = "IN_REVIEW";
    public static final String APPROVED = "APPROVED";
    public static final String SENT_BACK = "SENT_BACK";
    public static final String REPLACED = "REPLACED";

    public static final String READ_OFF = "OFF";
    public static final String READING = "READING";
    public static final String READ = "READ";
    public static final String READ_FAILED = "FAILED";

    @Id
    @Column(name = "id")
    private String id;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Column(name = "step_instance_id", nullable = false)
    private String stepInstanceId;

    @Column(name = "document_key", nullable = false)
    private String documentKey;

    @Column(name = "document_name", nullable = false)
    private String documentName;

    @Column(name = "files", nullable = false)
    private String files;

    @Column(name = "status", nullable = false)
    private String status;

    @Column(name = "uploaded_by")
    private String uploadedBy;

    @Column(name = "uploaded_by_role")
    private String uploadedByRole;

    @Column(name = "uploaded_at", nullable = false)
    private LocalDateTime uploadedAt;

    @Column(name = "reviewed_by")
    private String reviewedBy;

    @Column(name = "reviewed_at")
    private LocalDateTime reviewedAt;

    @Column(name = "review_note")
    private String reviewNote;

    @Column(name = "read_status", nullable = false)
    private String readStatus;

    @Column(name = "read_started_at")
    private LocalDateTime readStartedAt;

    @Column(name = "read_result")
    private String readResult;

    @Column(name = "read_error")
    private String readError;

    @Column(name = "created_at", insertable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private LocalDateTime updatedAt;
}

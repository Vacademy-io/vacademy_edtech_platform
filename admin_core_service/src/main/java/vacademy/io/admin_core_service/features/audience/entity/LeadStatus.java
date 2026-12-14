package vacademy.io.admin_core_service.features.audience.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UuidGenerator;

import java.sql.Timestamp;

/**
 * A per-institute lead pipeline status (e.g. New, Interested, Demo Scheduled).
 * Replaces the customStatuses list that previously lived inside the LEAD_SETTING JSON,
 * so statuses can be queried, filtered and reported on relationally.
 */
@Entity
@Table(name = "lead_status")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LeadStatus {

    @Id
    @UuidGenerator
    @Column(name = "id", nullable = false, unique = true)
    private String id;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    /** Stable code used on the lead + in triggers (e.g. NEW, INTERESTED). */
    @Column(name = "status_key", nullable = false, length = 100)
    private String statusKey;

    @Column(name = "label", nullable = false)
    private String label;

    @Column(name = "color", length = 20)
    private String color;

    @Column(name = "display_order", nullable = false)
    @Builder.Default
    private Integer displayOrder = 0;

    /** Status auto-applied to brand-new leads. */
    @Column(name = "is_default", nullable = false)
    @Builder.Default
    private Boolean isDefault = false;

    /** Soft delete — kept so historical references stay valid. */
    @Column(name = "is_active", nullable = false)
    @Builder.Default
    private Boolean isActive = true;

    /** System default (New/Converted/Lost): editable (rename/recolour) but not deletable. */
    /**
     * Whether this status is offered in the Lead Status FILTER dropdowns. Deliberately
     * separate from {@code isActive}: a hidden status is still assignable, still shown on
     * the leads that carry it, and still reportable — it is only kept out of the filter.
     */
    @Column(name = "show_in_filter", nullable = false)
    @Builder.Default
    private Boolean showInFilter = true;

    @Column(name = "is_system", nullable = false)
    @Builder.Default
    private Boolean isSystem = false;

    /**
     * The stage this row sits under (e.g. Lost for "Fees too high"); null for a stage or a
     * standalone status. Two levels only: a row with a parent never has children.
     */
    @Column(name = "parent_id")
    private String parentId;

    /**
     * The row's own status_key when top-level, else its parent's status_key. Outcome checks
     * (closed / converted / lost) compare on this so a sub-status behaves like its stage;
     * breakdowns keep grouping on status_key. Changes only when the row is moved.
     */
    @Column(name = "group_key", nullable = false, length = 100)
    private String groupKey;

    /** Manual status changes must pick a sub-status of this stage, not the stage itself. */
    @Column(name = "require_child", nullable = false)
    @Builder.Default
    private Boolean requireChild = false;

    /** The CRM asks the user to confirm before moving a lead into or out of this status. */
    @Column(name = "warn_on_change", nullable = false)
    @Builder.Default
    private Boolean warnOnChange = false;

    /** Every insert path (seeding, imports, disposition/AI seeding) gets a group_key without setting one. */
    @PrePersist
    void defaultGroupKey() {
        if (groupKey == null || groupKey.isBlank()) {
            groupKey = statusKey;
        }
    }

    /** User who created the row; null for rows seeded by the system. */
    @Column(name = "created_by")
    private String createdBy;

    /** User who last changed the row. */
    @Column(name = "updated_by")
    private String updatedBy;

    /** User who soft-deleted the row; cleared if it is reactivated. */
    @Column(name = "deleted_by")
    private String deletedBy;

    @Column(name = "deleted_at")
    private Timestamp deletedAt;

    @Column(name = "created_at", insertable = false, updatable = false)
    private Timestamp createdAt;

    @Column(name = "updated_at")
    private Timestamp updatedAt;
}

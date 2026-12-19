package vacademy.io.admin_core_service.features.audience.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;

/**
 * API shape for a lead pipeline status. Snake-cased so the frontend reads
 * status_key / display_order / is_default / is_active.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class LeadStatusDTO {
    private String id;
    private String instituteId;
    private String statusKey;
    private String label;
    private String color;
    private Integer displayOrder;
    private Boolean isDefault;
    private Boolean isActive;
    /** Offered in the Lead Status filter dropdowns. Null on update = leave unchanged. */
    private Boolean showInFilter;
    private Boolean isSystem;
    /**
     * The stage this status sits under. On update: absent = unchanged, "" = move to top level,
     * an id = move under that stage.
     */
    private String parentId;
    /** Read-only: own key for a top-level status, the parent's key for a sub-status. */
    private String groupKey;
    /** Manual changes must pick a sub-status of this stage. Null on update = unchanged. */
    private Boolean requireChild;
    /** Confirm before a lead is moved into or out of this status. Null on update = unchanged. */
    private Boolean warnOnChange;
    /** Read-only: active leads currently on this status (usage endpoint only). */
    private Long leadCount;
    /** Audit trail — who created / last changed / deleted the row (read-only). */
    private String createdBy;
    private String updatedBy;
    private String deletedBy;

    public static LeadStatusDTO from(LeadStatus s) {
        return LeadStatusDTO.builder()
                .id(s.getId())
                .instituteId(s.getInstituteId())
                .statusKey(s.getStatusKey())
                .label(s.getLabel())
                .color(s.getColor())
                .displayOrder(s.getDisplayOrder())
                .isDefault(s.getIsDefault())
                .isActive(s.getIsActive())
                .showInFilter(s.getShowInFilter())
                .isSystem(s.getIsSystem())
                .parentId(s.getParentId())
                .groupKey(s.getGroupKey() != null ? s.getGroupKey() : s.getStatusKey())
                .requireChild(s.getRequireChild())
                .warnOnChange(Boolean.TRUE.equals(s.getWarnOnChange()))
                .createdBy(s.getCreatedBy())
                .updatedBy(s.getUpdatedBy())
                .deletedBy(s.getDeletedBy())
                .build();
    }
}

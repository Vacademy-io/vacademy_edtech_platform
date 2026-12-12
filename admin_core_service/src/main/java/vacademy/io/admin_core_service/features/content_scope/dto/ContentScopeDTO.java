package vacademy.io.admin_core_service.features.content_scope.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * What the content-ownership rules mean for the caller in one institute.
 * {@code enabled}: CONTENT_OWNERSHIP_SETTING.branchLectures is on. {@code restricted}: the caller
 * is branch-scoped, so may only write lectures linked to {@code batch_ids} and nothing else, unless
 * {@code shared_content}.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ContentScopeDTO {
    private boolean enabled;
    private boolean restricted;
    private List<String> batchIds;
    /**
     * The caller is restricted and holds a role in CONTENT_OWNERSHIP_SETTING.sharedContentRoles:
     * lectures any of {@code batch_ids} use, subjects and modules may be changed too.
     */
    private boolean sharedContent;
}

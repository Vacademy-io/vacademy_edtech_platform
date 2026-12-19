package vacademy.io.admin_core_service.features.applications.stages;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/** @param stepId for {@link StageMoment#STEP} only */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record StageRuleDTO(StageMoment moment, String stepId, String leadStatusId) {
}

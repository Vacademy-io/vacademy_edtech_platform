package vacademy.io.admin_core_service.features.assignment_ai_evaluation.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

/** Saves the AI check criteria of an assignment; {@code criteria: null} clears them. */
@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class AssignmentAiCriteriaRequest {
    private AssignmentAiCriteria criteria;
}

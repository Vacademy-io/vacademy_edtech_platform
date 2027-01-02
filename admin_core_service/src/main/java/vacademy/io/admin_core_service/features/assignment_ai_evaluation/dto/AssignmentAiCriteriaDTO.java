package vacademy.io.admin_core_service.features.assignment_ai_evaluation.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

/**
 * The AI check criteria of one assignment slide, for the criteria editor: the teacher's criteria
 * (null when the AI writes its own), the assignment's total marks they must add up to, and the
 * assignment's text, which the editor's "generate with AI" tab writes criteria from.
 */
@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class AssignmentAiCriteriaDTO {
    private String slideId;
    private Double totalMarks;
    private String assignmentText;
    private AssignmentAiCriteria criteria;
}

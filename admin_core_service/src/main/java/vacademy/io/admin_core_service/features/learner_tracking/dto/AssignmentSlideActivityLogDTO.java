package vacademy.io.admin_core_service.features.learner_tracking.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategy;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

import java.sql.Timestamp;
import java.util.List;

@Data
@JsonNaming(PropertyNamingStrategy.SnakeCaseStrategy.class)
public class AssignmentSlideActivityLogDTO {
    private String id;

    private String commaSeparatedFileIds;

    private Timestamp dateSubmitted;

    private Double marks;

    private String feedback;

    private String checkedFileId;

    private Boolean lateSubmission;

    /** Typed answers to the assignment's own questions; see {@link AssignmentQuestionAnswerDTO}. */
    private List<AssignmentQuestionAnswerDTO> answers;
}

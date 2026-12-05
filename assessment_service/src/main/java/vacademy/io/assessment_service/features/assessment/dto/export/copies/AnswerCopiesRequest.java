package vacademy.io.assessment_service.features.assessment.dto.export.copies;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import vacademy.io.assessment_service.features.assessment.dto.AssessmentUserFilter;

import java.util.List;

/**
 * Which submissions to list answer copies for: the checked rows, or everything the
 * Submissions tab is showing (the same filter the list and the report ZIP use).
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class AnswerCopiesRequest {
    private String assessmentId;
    private String instituteId;
    /** Explicit selection. If present and non-empty, takes precedence over {@code filter}. */
    private List<String> attemptIds;
    private AssessmentUserFilter filter;
}

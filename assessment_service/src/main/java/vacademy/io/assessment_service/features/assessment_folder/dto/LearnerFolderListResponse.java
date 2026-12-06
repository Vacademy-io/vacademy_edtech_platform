package vacademy.io.assessment_service.features.assessment_folder.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class LearnerFolderListResponse {
    /** Only folders holding at least one assessment this learner can see. */
    @Builder.Default
    private List<AssessmentFolderDto> folders = new ArrayList<>();
    /** Visible assessments that are not in any active folder ("Others"). */
    private Long unfiledCount;
    /** True when this is the nested answer (the request asked for it and this server supports it). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Boolean nested;
    /** Nested only: the open folder (null at the top level, or when students cannot see it). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private AssessmentFolderDto parent;
    /** Nested only: the open folder's ancestors that students see, top level first, the open folder excluded. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private List<AssessmentFolderDto> path;
}

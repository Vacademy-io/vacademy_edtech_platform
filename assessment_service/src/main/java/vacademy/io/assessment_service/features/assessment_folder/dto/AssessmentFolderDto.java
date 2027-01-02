package vacademy.io.assessment_service.features.assessment_folder.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class AssessmentFolderDto {
    private String id;
    private String name;
    private String description;
    private String imageUrl;
    private Integer displayOrder;
    private String status;
    private String parentId;
    /** Admin: every non-deleted assessment in the folder. Learner: only the ones this learner can see. */
    private Long assessmentCount;
    /** Learner nested list only: tests in this folder and all its subfolders. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long totalCount;
    /** Learner nested list only: subfolders the learner sees inside this folder. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long subfolderCount;
    /**
     * Learner list only: tests open right now (bound_start_time to bound_end_time) in this folder.
     * In the nested list it includes every folder under it.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long liveCount;
    /** Learner list only: tests that have not opened yet, counted like liveCount. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long upcomingCount;
}

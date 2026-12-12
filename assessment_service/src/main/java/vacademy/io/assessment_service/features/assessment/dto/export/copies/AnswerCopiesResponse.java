package vacademy.io.assessment_service.features.assessment.dto.export.copies;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * One row per selected submission, in the order the Submissions tab lists them. A
 * submission with no uploaded copy is still listed (both file ids null) so the
 * download can say who was left out.
 */
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class AnswerCopiesResponse {
    private List<Item> items;

    @Getter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Item {
        private String attemptId;
        private String studentName;
        private String username;
        private String email;
        /** The sheet the learner (or an admin for them) uploaded: attempt_data "fileId". */
        private String originalFileId;
        /** The checked copy from manual or AI checking: student_attempt.evaluated_file_id. */
        private String checkedFileId;
    }
}

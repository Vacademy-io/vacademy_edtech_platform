package vacademy.io.assessment_service.features.assessment_folder.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/** Same audience fields the learner assessment list sends. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class LearnerFolderListRequest {
    private List<String> batchIds = new ArrayList<>();
    private List<String> userIds = new ArrayList<>();
    private List<String> assessmentTypes = new ArrayList<>();
    /**
     * True = subfolder-aware answer: only the folders directly inside parentId (null = top
     * level), with counts that include their subfolders. Absent or false = the flat list
     * older app versions read (every folder holding a test, one level).
     */
    private Boolean nested;
    /** With nested: the open folder whose subfolders are wanted; null = top level. */
    private String parentId;
}

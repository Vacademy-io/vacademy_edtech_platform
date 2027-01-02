package vacademy.io.admin_core_service.features.assignment_ai_evaluation.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * A teacher's marking criteria for the AI check of an assignment: the same shape the assessment
 * criteria editor uses ({@code max_marks} plus named criteria with their marks).
 */
@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class AssignmentAiCriteria {

    private Double maxMarks;
    private List<Item> criteria = new ArrayList<>();

    @Data
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Item {
        private String name;
        private String description;
        private Double maxMarks;
    }
}

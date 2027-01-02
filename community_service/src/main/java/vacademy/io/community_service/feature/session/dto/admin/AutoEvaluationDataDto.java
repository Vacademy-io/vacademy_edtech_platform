package vacademy.io.community_service.feature.session.dto.admin;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonIgnoreProperties(ignoreUnknown = true) // Important for flexibility
public class AutoEvaluationDataDto {
    @JsonAlias({ "correctOptionIds", "correct_option_ids" })
    private List<String> correctOptionIds;
    private String answer;
    /** NUMERIC answer key. Stored camelCase by the question writer; snake_case accepted too. */
    @JsonAlias({ "validAnswers", "valid_answers" })
    private List<String> validAnswers;
    // Add other fields if other question types have different data structures in
    // autoEvaluationJson.data
}
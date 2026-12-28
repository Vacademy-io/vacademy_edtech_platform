package vacademy.io.admin_core_service.features.year_review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/** A learner's own story of the year. {@code available} false carries nothing else. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record LearnerYearReviewDTO(boolean available, Integer year, JsonNode story, JsonNode theme,
                                   String closingMessage) {

    public static LearnerYearReviewDTO none() {
        return new LearnerYearReviewDTO(false, null, null, null, null);
    }
}

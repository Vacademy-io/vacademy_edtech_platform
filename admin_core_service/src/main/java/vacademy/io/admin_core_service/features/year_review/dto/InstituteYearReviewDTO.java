package vacademy.io.admin_core_service.features.year_review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.time.Instant;

/** The institute's review for its admins. {@code available} false carries nothing else. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record InstituteYearReviewDTO(boolean available, Integer year, JsonNode review, Learners learners) {

    public static InstituteYearReviewDTO none() {
        return new InstituteYearReviewDTO(false, null, null, null);
    }

    /**
     * What learners get, and the two things an admin may change about it: on or off, and the
     * closing message. {@code sample} is one learner's story without the name, for the preview.
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Learners(boolean on, Instant from, Instant until, String closingMessage,
                           long stories, long opened, JsonNode sample, JsonNode theme) {
    }
}

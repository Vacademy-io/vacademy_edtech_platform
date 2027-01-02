package vacademy.io.admin_core_service.features.slide.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;
import java.util.Map;

/**
 * Website visitors' answers to a SCORM package shown by a scormViewer section with
 * saveResponses on (see ScormPageResponseService).
 */
public final class ScormPageResponseDTO {

    private ScormPageResponseDTO() {
    }

    /** What a site page sends while a visitor works through the package. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SaveRequest(
            /* Random id the page makes for the visit (a UUID). */
            String visitId,
            String instituteId,
            /* Tag of the site (course_catalogue) the page belongs to. */
            String catalogueTag,
            /* The section's launchUrl, exactly as stored in the page. */
            String launchUrl,
            /* The cmi.* values the package has set so far. */
            Map<String, Object> cmi) {
    }

    /** One question of a visit, as the package reported it. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Answer(String key, String question, String response, String result) {
    }

    /** A question seen in the responses, in first-seen order (the columns of an export). */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Question(String key, String question) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Row(
            String id,
            Long createdAt,
            Long updatedAt,
            String completionStatus,
            String successStatus,
            Double scoreRaw,
            List<Answer> answers) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ResponsePage(
            List<Row> content,
            int pageNo,
            int pageSize,
            long totalElements,
            int totalPages,
            boolean last,
            List<Question> questions) {
    }
}

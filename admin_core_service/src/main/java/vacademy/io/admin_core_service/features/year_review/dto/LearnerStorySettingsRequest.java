package vacademy.io.admin_core_service.features.year_review.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * What an admin changes about the learners' stories. A setting that is not sent stays as it is;
 * an empty closing message goes back to the app's own wording.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record LearnerStorySettingsRequest(Boolean on, String closingMessage) {

    public static final int MAX_CLOSING_MESSAGE = 240;

    /** The words of the activity log. */
    public String whatChanged() {
        if (on == null) {
            return "changed the closing message of the learners' year review";
        }
        return "turned the learners' year review " + (on ? "on" : "off")
                + (closingMessage == null ? "" : " and changed its closing message");
    }
}

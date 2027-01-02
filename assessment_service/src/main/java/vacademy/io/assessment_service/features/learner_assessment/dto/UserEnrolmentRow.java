package vacademy.io.assessment_service.features.learner_assessment.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One enrolment row of a learner in a batch, as returned by admin_core's
 * {@code /internal/learner/v1/enrolments-of-user}: the batch and the status stored on the row.
 *
 * <p>admin_core serialises its projection with SnakeCaseStrategy, so snake_case is the expected
 * wire form. The batch id is also read from the camelCase spelling: if the two services ever
 * disagree, Jackson would leave the field null without an error.
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class UserEnrolmentRow {

    @JsonProperty("package_session_id")
    @JsonAlias("packageSessionId")
    private String packageSessionId;

    /** The stored text, whatever it is and however it is spelled. */
    @JsonProperty("status")
    private String status;
}

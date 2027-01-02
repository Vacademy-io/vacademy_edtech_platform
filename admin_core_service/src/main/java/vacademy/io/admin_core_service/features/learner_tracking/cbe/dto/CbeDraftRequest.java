package vacademy.io.admin_core_service.features.learner_tracking.cbe.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

/**
 * {@code PUT .../question-slide/cbe/draft}: the answer the learner is still working on. The
 * learner is the token holder. {@code answer} has the submit shape ({@code {"parts": {...}}});
 * {@code savedAtMillis} is the browser time of the edit, so a late, older save is ignored.
 */
@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class CbeDraftRequest {
    private String slideId;
    private JsonNode answer;
    private Long savedAtMillis;
}

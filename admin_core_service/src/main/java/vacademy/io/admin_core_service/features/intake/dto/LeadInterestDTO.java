package vacademy.io.admin_core_service.features.intake.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

/** What one lead asked about, in order of preference. Empty programmes = only the intake is known. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record LeadInterestDTO(String responseId, String intakeId, String intakeName, List<Programme> programmes) {

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Programme(String id, String packageName, String levelName) {
    }
}

package vacademy.io.admin_core_service.features.intake.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

/** What a public form shows. Empty programmes = nothing to ask. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record IntakeChoicesDTO(String intakeName, int maxChoices, List<Option> programmes) {

    public static final IntakeChoicesDTO NONE = new IntakeChoicesDTO(null, 0, List.of());

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Option(String id, String packageName, String levelName) {
    }
}

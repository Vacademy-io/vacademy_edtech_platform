package vacademy.io.admin_core_service.features.intake.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

/** intakeId null = the list collects for no intake. applyToExisting is only read on save. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record LeadListIntakeDTO(String intakeId, boolean askVisitor, int maxChoices, List<String> programmeIds,
                                boolean applyToExisting) {
}

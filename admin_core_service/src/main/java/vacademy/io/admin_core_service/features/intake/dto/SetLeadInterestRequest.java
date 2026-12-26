package vacademy.io.admin_core_service.features.intake.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

/** Replaces what these leads are interested in. intakeId null clears it. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record SetLeadInterestRequest(List<String> responseIds, String intakeId, List<String> programmeIds) {
}

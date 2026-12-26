package vacademy.io.admin_core_service.features.applications.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

/** A selection step for one person. application is null when the flow was started without one. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record SelectionDTO(String intakeName, Long number, String message, List<ChoiceDTO> choices, boolean canRespond,
                           boolean hasApplication) {
}

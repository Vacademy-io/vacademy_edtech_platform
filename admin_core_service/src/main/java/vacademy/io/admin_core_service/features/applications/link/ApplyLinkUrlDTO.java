package vacademy.io.admin_core_service.features.applications.link;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ApplyLinkUrlDTO(String intakeId, String intakeName, String url) {
}

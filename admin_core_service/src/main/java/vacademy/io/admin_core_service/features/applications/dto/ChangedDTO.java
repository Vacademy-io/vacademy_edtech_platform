package vacademy.io.admin_core_service.features.applications.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/** skipped = already answered, enrolled or closed, so left as they were. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ChangedDTO(int changed, int skipped) {
}

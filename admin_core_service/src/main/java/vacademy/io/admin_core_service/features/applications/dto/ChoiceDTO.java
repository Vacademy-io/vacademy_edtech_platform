package vacademy.io.admin_core_service.features.applications.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.time.LocalDate;

/** expired = an offer nobody answered in time. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ChoiceDTO(String id, String programmeId, String programmeName, String levelName, int preference,
                        String decision, LocalDate offerExpiresOn, boolean expired) {
}

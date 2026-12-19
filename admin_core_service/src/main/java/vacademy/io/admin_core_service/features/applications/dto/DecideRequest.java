package vacademy.io.admin_core_service.features.applications.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.time.LocalDate;
import java.util.List;

/** offerExpiresOn is used for offers only; null = the number of days set on the selection step. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record DecideRequest(String programmeId, List<String> applicationIds, String decision, LocalDate offerExpiresOn,
                            boolean tellFamily) {
}

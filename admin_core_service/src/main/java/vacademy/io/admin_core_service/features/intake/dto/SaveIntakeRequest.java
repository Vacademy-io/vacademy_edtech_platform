package vacademy.io.admin_core_service.features.intake.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.time.LocalDate;
import java.util.List;

/** The whole intake as the admin left it; programmes missing from the list are taken off. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record SaveIntakeRequest(String name, String sessionId, String subOrgId, LocalDate opensOn, LocalDate closesOn,
                                String status, List<Programme> programmes) {

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Programme(String packageId, String levelId, Integer seats) {
    }
}

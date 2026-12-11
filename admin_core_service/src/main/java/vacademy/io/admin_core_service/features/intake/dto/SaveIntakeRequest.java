package vacademy.io.admin_core_service.features.intake.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.time.LocalDate;
import java.util.List;

/** The whole intake as the admin left it; programmes missing from the list are taken off, applications left out are unchanged. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record SaveIntakeRequest(String name, String sessionId, String subOrgId, LocalDate opensOn, LocalDate closesOn,
                                String status, List<Programme> programmes, Applications applications) {

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Programme(String packageId, String levelId, Integer seats) {
    }

    /** flowId null = people cannot apply to this intake. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Applications(String flowId, Integer maxChoices, boolean fillOnline) {
    }
}

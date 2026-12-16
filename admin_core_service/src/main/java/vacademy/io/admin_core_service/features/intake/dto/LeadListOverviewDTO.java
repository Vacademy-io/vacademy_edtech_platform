package vacademy.io.admin_core_service.features.intake.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * One lead list for the lead lists page: the intake it collects for (null = none), the programmes it is
 * fixed to, and what its leads asked about. Asked is empty for a caller who may not see every lead.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record LeadListOverviewDTO(String audienceId, String intakeId, boolean askVisitor, List<String> programmeIds,
                                  List<Asked> asked) {

    /** programmeId null = these leads named the intake only. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Asked(String intakeId, String programmeId, long people) {
    }
}

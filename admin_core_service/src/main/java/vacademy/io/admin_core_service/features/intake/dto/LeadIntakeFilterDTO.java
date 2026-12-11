package vacademy.io.admin_core_service.features.intake.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import lombok.Data;

import java.util.List;

/** Any of the programmes, or with none named any lead of the intakes. */
@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class LeadIntakeFilterDTO {
    private List<String> intakeIds;
    private List<String> programmeIds;

    public boolean hasAny() {
        return (intakeIds != null && !intakeIds.isEmpty()) || (programmeIds != null && !programmeIds.isEmpty());
    }
}

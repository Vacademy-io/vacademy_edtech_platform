package vacademy.io.admin_core_service.features.intake.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import lombok.Data;

import java.util.List;

/** A lead matches when it is in any of the intakes, asked for any of the programmes, or is undecided in one of undecidedIntakeIds. */
@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class LeadIntakeFilterDTO {
    private List<String> intakeIds;
    private List<String> programmeIds;
    private List<String> undecidedIntakeIds;
    /** Leads with no session or course at all. Used on its own: the lists above are ignored with it. */
    private Boolean withoutIntake;

    private static boolean has(List<String> ids) {
        return ids != null && !ids.isEmpty();
    }

    public boolean hasAny() {
        return has(intakeIds) || has(programmeIds) || has(undecidedIntakeIds) || Boolean.TRUE.equals(withoutIntake);
    }
}

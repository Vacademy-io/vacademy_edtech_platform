package vacademy.io.admin_core_service.features.intake.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.time.LocalDate;
import java.util.List;

/** People counts are null for a caller who may not see every lead of the institute. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record IntakeDTO(String id, String name, String sessionId, String sessionName, String subOrgId,
                        LocalDate opensOn, LocalDate closesOn, String status, Long people, Long undecided,
                        List<Programme> programmes, List<LeadList> leadLists,
                        SaveIntakeRequest.Applications applications) {

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Programme(String id, String packageId, String packageName, String levelId, String levelName,
                            Integer seats, Long people) {
    }

    /** A lead list that collects for this intake. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record LeadList(String id, String name) {
    }
}

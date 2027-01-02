package vacademy.io.admin_core_service.features.applications.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

/** An intake people can apply to, with how each programme is filling up. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ApplicationIntakeDTO(String id, String name, String status, String flowId, String flowName, int maxChoices,
                                   boolean hasSelection, boolean canDecide, long applications, List<Programme> programmes) {

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Programme(String id, String programmeName, String levelName, Integer seats, long applicants,
                            long offered, long accepted, long waitlisted, String departmentName) {
    }
}

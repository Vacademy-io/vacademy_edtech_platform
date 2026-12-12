package vacademy.io.admin_core_service.features.applications.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

/** Where somebody can be enrolled. No programmes = no application, so any batch may be chosen. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record EnrolOptionsDTO(boolean hasApplication, List<Programme> programmes, boolean automatic, String enrolledBatchName) {

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Programme(String id, String programmeName, String levelName, boolean chosen, List<Batch> batches) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Batch(String id, String name, List<FeePlan> feePlans) {
    }

    /** A fee plan the batch is offered on. One = used by itself; several = staff choose; none = no bills. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record FeePlan(String id, String name, java.math.BigDecimal total, List<Option> options) {
    }

    /** A part of the plan only some students take, such as transport. total above leaves these out. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Option(String id, String name, java.math.BigDecimal total) {
    }
}

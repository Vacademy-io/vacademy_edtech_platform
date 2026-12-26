package vacademy.io.admin_core_service.features.site_plan.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

/** A field left null is not changed. note "", roads "" and rate_per_sqft 0 clear theirs. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class SitePlanUnitsUpdateRequest {

    private List<Change> units;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Change {
        private String code;
        private String status;
        private String note;
        private String roads;
        private BigDecimal ratePerSqft;
    }
}

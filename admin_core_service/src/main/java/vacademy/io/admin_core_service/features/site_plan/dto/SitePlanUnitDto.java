package vacademy.io.admin_core_service.features.site_plan.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.sql.Timestamp;

/** One plot. note and updated_at are filled for staff only and absent from the public answer. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class SitePlanUnitDto {
    private String code;
    private String dimensions;
    private BigDecimal areaSqft;
    private String status;
    private String roads;
    private BigDecimal ratePerSqft;
    private String note;
    private Timestamp updatedAt;
}

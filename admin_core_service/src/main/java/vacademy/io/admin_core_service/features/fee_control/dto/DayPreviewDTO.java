package vacademy.io.admin_core_service.features.fee_control.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;

/** What a day holds for one centre: its payments, its voided payments, the totals, and its close if it has one. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class DayPreviewDTO {
    private String instituteId;
    private String subOrgId;
    private LocalDate businessDate;
    private String timeZone;
    private boolean closed;
    private DayCloseDTO close;
    private DayExpectedDTO expected;
    private List<DayPaymentDTO> payments;
    /** Payments of this day that were voided; not part of the totals. */
    private List<DayPaymentDTO> voided;
}

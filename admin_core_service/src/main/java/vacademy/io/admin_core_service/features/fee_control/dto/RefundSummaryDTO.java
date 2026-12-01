package vacademy.io.admin_core_service.features.fee_control.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Completed refunds of a date range: the total, per centre, and per day, centre and mode. Returned payments are not refunds and are not counted here. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class RefundSummaryDTO {
    private String instituteId;
    private LocalDate from;
    private LocalDate to;
    private BigDecimal refunded;
    private int count;
    private List<RefundTotalDTO> byCentre;
    private List<RefundTotalDTO> rows;
}

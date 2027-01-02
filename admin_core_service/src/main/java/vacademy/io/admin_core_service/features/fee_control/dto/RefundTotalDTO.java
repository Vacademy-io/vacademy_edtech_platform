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

/** Money refunded on a day for a centre ({@code subOrgId} null = the institute itself), per refund mode. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class RefundTotalDTO {
    private LocalDate refundDate;
    private String subOrgId;
    private String refundMode;
    private BigDecimal refunded;
    private int count;
    /** Per-centre totals only: what the centre collected, what was returned unpaid, and the net. */
    private BigDecimal collected;
    private Integer collectedCount;
    private BigDecimal returned;
    private BigDecimal net;
}

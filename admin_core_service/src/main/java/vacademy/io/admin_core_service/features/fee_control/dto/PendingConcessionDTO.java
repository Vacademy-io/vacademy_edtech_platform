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

/** A concession request waiting for a decision. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class PendingConcessionDTO {
    private String studentFeePaymentId;
    private String userId;
    private String learnerName;
    private String subOrgId;
    private String userPlanId;
    private BigDecimal amount;
    private BigDecimal amountExpected;
    private String reason;
    private String requestedBy;
    private LocalDateTime requestedAt;
    private boolean canDecide;
}

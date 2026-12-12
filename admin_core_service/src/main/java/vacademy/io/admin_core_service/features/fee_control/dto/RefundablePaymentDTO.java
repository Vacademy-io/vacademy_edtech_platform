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

/** What a payment holds for a refund: how much can still go back and the bills it paid. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class RefundablePaymentDTO {
    private String paymentLogId;
    private String userId;
    private String subOrgId;
    private BigDecimal paymentAmount;
    private String currency;
    private String paymentStatus;
    private BigDecimal refundedAmount;
    private BigDecimal pendingAmount;
    private BigDecimal refundableBalance;
    private BigDecimal notOnBills;
    private List<RefundBillDTO> bills;
    private List<FeeRefundDTO> refunds;
}

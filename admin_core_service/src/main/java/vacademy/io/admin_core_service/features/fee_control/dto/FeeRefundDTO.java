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

/** A refund or a returned payment. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class FeeRefundDTO {
    private String id;
    private String instituteId;
    private String subOrgId;
    private String userId;
    private String paymentLogId;
    private String kind;
    private BigDecimal amount;
    private String currency;
    private String status;
    private String reason;
    private List<RefundBillDTO> reopenBills;
    private String refundMode;
    private String refundReference;
    private LocalDate refundDate;
    private String bounceChargeDueId;
    private String requestedBy;
    private String decidedBy;
    private LocalDateTime decidedAt;
    private String decisionNote;
    /** A request its requester (or an admin) took back; stored with status REJECTED. */
    private boolean withdrawn;
    private String completedBy;
    private LocalDateTime completedAt;
    private LocalDateTime createdAt;
}

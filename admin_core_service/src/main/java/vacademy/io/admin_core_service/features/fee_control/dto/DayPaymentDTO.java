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

/** One hand-recorded payment of a day. The void fields are set on a voided payment only. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class DayPaymentDTO {
    private String paymentLogId;
    private String userId;
    private String learnerName;
    private BigDecimal amount;
    private String currency;
    /** Mode code as recorded; null when none was given. */
    private String mode;
    private String subMode;
    private String reference;
    private String recordedByUserId;
    private LocalDateTime recordedAt;
    private LocalDate paymentDate;
    private String status;
    private String voidedAt;
    private String voidedBy;
    private String voidReason;
}

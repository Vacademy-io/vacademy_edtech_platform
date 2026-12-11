package vacademy.io.admin_core_service.features.onboarding.payment;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/** One person's fee on a payment step. Everything about the money is read from the invoice. */
@Data
@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class OnboardingPaymentDTO {
    private String stepInstanceId;
    private String title;
    private String instructions;
    private BigDecimal amount;
    private String currency;
    private LocalDate dueDate;
    /** PREPARING | DUE | PAID | WAIVED | CANCELLED */
    private String status;
    private String invoiceId;
    private String invoiceNumber;
    /** The page that takes the payment; staff can send it to the payer. */
    private String paymentLink;
    private String waivedReason;
    private Boolean canManage;
}

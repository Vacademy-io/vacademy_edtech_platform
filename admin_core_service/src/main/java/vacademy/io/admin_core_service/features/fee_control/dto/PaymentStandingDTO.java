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

/**
 * Where a recorded payment stands for refunds and returns, for a list that shows many payments
 * at once. {@code id} is the id that was asked about (a payment's own id, or the id of the fee
 * receipt issued for it); {@code paymentLogId} is the payment itself, the id every refund and
 * return route takes.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class PaymentStandingDTO {

    /** No refund asked for, none made, not returned. */
    public static final String NONE = "NONE";
    /** Only a request that is waiting or approved; nothing has gone back yet. */
    public static final String REFUND_PENDING = "REFUND_PENDING";
    public static final String PARTLY_REFUNDED = "PARTLY_REFUNDED";
    public static final String REFUNDED = "REFUNDED";
    /** Returned unpaid (bounced). */
    public static final String RETURNED = "RETURNED";

    private String id;
    private String paymentLogId;
    private String userId;
    private String subOrgId;
    private BigDecimal paymentAmount;
    private String currency;
    private String paymentStatus;
    private String vendor;
    /** Recorded by staff (cash, cheque, transfer), not taken by a payment gateway. */
    private boolean handRecorded;
    private String paymentMode;
    private String paymentReference;
    private LocalDate paymentDate;
    private LocalDateTime recordedAt;
    /** Completed refunds. */
    private BigDecimal refundedAmount;
    /** Refund requests waiting for a decision or approved and not yet paid out. */
    private BigDecimal pendingAmount;
    /** The payment less what has been refunded; zero for a returned payment. */
    private BigDecimal netAmount;
    private BigDecimal refundableBalance;
    /** One of NONE, REFUND_PENDING, PARTLY_REFUNDED, REFUNDED, RETURNED. */
    private String refundState;
    /** A refund or a return is on record (waiting, approved or done): the payment cannot be voided or deleted. */
    private boolean refundOnRecord;
    /** The ids of this payment's refunds that were paid out; an account history line names one as its reference. */
    private java.util.List<String> completedRefundIds;
    /** The payment has a line of its own in the learner's account history. */
    private boolean inAccountHistory;
    /** The caller may ask for a refund on it now. */
    private boolean canRequestRefund;
    /** The caller may mark it returned now. */
    private boolean canMarkReturned;
}

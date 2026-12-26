package vacademy.io.admin_core_service.features.fee_control.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Money going back out of a recorded fee payment: a refund ({@code kind} REFUND, which is
 * requested, decided and then completed once the money has been returned) or a returned
 * payment ({@code kind} BOUNCE, recorded in one step as COMPLETED).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "fee_refund")
public class FeeRefund {

    public static final String KIND_REFUND = "REFUND";
    public static final String KIND_BOUNCE = "BOUNCE";

    public static final String REQUESTED = "REQUESTED";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
    public static final String COMPLETED = "COMPLETED";

    /**
     * How a withdrawn request's decision note starts. A request taken back by its requester is
     * stored as REJECTED (the status column admits no other value) and told apart by this.
     */
    public static final String WITHDRAWN_NOTE = "WITHDRAWN";

    @Id
    @UuidGenerator
    @Column(name = "id")
    private String id;

    @Column(name = "institute_id", nullable = false, updatable = false)
    private String instituteId;

    /** The centre the payment is filed under; null = the institute itself. */
    @Column(name = "sub_org_id", updatable = false)
    private String subOrgId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private String userId;

    @Column(name = "payment_log_id", nullable = false, updatable = false)
    private String paymentLogId;

    @Column(name = "kind", nullable = false, updatable = false)
    private String kind;

    @Column(name = "amount", nullable = false, updatable = false)
    private BigDecimal amount;

    @Column(name = "currency", updatable = false)
    private String currency;

    @Column(name = "status", nullable = false)
    private String status;

    @Column(name = "reason")
    private String reason;

    /** The bills that become due again, as a JSON list of {student_fee_payment_id, amount}. */
    @Column(name = "reopen_json")
    private String reopenJson;

    @Column(name = "refund_mode")
    private String refundMode;

    @Column(name = "refund_reference")
    private String refundReference;

    @Column(name = "refund_date")
    private LocalDate refundDate;

    @Column(name = "bounce_charge_due_id")
    private String bounceChargeDueId;

    @Column(name = "requested_by", updatable = false)
    private String requestedBy;

    @Column(name = "decided_by")
    private String decidedBy;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    @Column(name = "decision_note")
    private String decisionNote;

    @Column(name = "completed_by")
    private String completedBy;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /** True for a request that was taken back rather than rejected by someone who decides. */
    public boolean isWithdrawn() {
        return REJECTED.equals(status) && decisionNote != null && decisionNote.startsWith(WITHDRAWN_NOTE);
    }

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}

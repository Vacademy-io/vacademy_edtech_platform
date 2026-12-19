package vacademy.io.admin_core_service.features.fee_control.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * One day's hand-recorded fee collection of a centre ({@code subOrgId} null = the institute
 * itself), as it stood when the day was closed, next to the cash that was counted. A reopened
 * close keeps its figures and stays as history; the day can then be closed again.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "fee_day_close")
public class FeeDayClose {

    public static final String STATUS_CLOSED = "CLOSED";
    public static final String STATUS_REOPENED = "REOPENED";

    @Id
    @UuidGenerator
    @Column(name = "id")
    private String id;

    @Column(name = "institute_id", nullable = false, updatable = false)
    private String instituteId;

    @Column(name = "sub_org_id", updatable = false)
    private String subOrgId;

    @Column(name = "business_date", nullable = false, updatable = false)
    private LocalDate businessDate;

    @Column(name = "status", nullable = false)
    private String status = STATUS_CLOSED;

    /** Totals and counts per payment mode, as computed at close (JSON). */
    @Column(name = "expected_json", columnDefinition = "TEXT", updatable = false)
    private String expectedJson;

    @Column(name = "expected_cash", nullable = false, updatable = false)
    private BigDecimal expectedCash = BigDecimal.ZERO;

    @Column(name = "counted_cash", updatable = false)
    private BigDecimal countedCash;

    /** Counted minus expected cash; null when no count was given. */
    @Column(name = "variance", updatable = false)
    private BigDecimal variance;

    @Column(name = "deposit_amount", updatable = false)
    private BigDecimal depositAmount;

    @Column(name = "deposit_reference", updatable = false)
    private String depositReference;

    @Column(name = "note", updatable = false)
    private String note;

    @Column(name = "closed_by_user_id", updatable = false)
    private String closedByUserId;

    @Column(name = "closed_at", nullable = false, updatable = false)
    private LocalDateTime closedAt;

    @Column(name = "reopened_by_user_id")
    private String reopenedByUserId;

    @Column(name = "reopened_at")
    private LocalDateTime reopenedAt;

    @Column(name = "reopen_reason")
    private String reopenReason;
}

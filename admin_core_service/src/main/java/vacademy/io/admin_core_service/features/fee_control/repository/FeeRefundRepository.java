package vacademy.io.admin_core_service.features.fee_control.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.fee_control.entity.FeeRefund;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface FeeRefundRepository extends JpaRepository<FeeRefund, String> {

    /** The row, locked for the rest of the transaction: a decision or a completion happens once. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM FeeRefund r WHERE r.id = :id")
    Optional<FeeRefund> findForUpdate(@Param("id") String id);

    List<FeeRefund> findByPaymentLogIdOrderByCreatedAtAsc(String paymentLogId);

    /** True when the payment has a refund or return that is open or done (anything but REJECTED). */
    @Query("SELECT COUNT(r) > 0 FROM FeeRefund r WHERE r.paymentLogId = :paymentLogId AND r.status <> 'REJECTED'")
    boolean existsLiveForPayment(@Param("paymentLogId") String paymentLogId);

    /** What has gone back out of a payment, or is set to: every row in one of {@code statuses}. */
    @Query("SELECT COALESCE(SUM(r.amount), 0) FROM FeeRefund r WHERE r.paymentLogId = :paymentLogId "
            + "AND r.kind = 'REFUND' AND r.status IN (:statuses)")
    BigDecimal sumRefunds(@Param("paymentLogId") String paymentLogId, @Param("statuses") Collection<String> statuses);

    /** Refunds and returns of an institute, newest first. */
    @Query("SELECT r FROM FeeRefund r WHERE r.instituteId = :instituteId "
            + "AND r.status IN (:statuses) AND r.kind IN (:kinds) "
            + "ORDER BY r.createdAt DESC, r.id DESC")
    List<FeeRefund> findOfInstitute(@Param("instituteId") String instituteId,
                                    @Param("statuses") Collection<String> statuses,
                                    @Param("kinds") Collection<String> kinds,
                                    org.springframework.data.domain.Pageable page);

    /** Completed refunds (not returns) of an institute dated in a range. */
    @Query("SELECT r FROM FeeRefund r WHERE r.instituteId = :instituteId AND r.kind = 'REFUND' "
            + "AND r.status = 'COMPLETED' AND r.refundDate >= :from AND r.refundDate <= :to "
            + "ORDER BY r.refundDate, r.completedAt")
    List<FeeRefund> findCompletedRefunds(@Param("instituteId") String instituteId,
                                         @Param("from") LocalDate from, @Param("to") LocalDate to);
}

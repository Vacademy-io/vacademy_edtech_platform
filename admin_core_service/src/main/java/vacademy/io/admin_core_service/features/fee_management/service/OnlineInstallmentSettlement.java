package vacademy.io.admin_core_service.features.fee_management.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.admin_core_service.features.fee_management.repository.StudentFeeAllocationLedgerRepository;
import vacademy.io.admin_core_service.features.invoice.repository.InvoicePaymentLogMappingRepository;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.enums.PaymentOptionType;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;
import vacademy.io.common.logging.SentryLogger;
import vacademy.io.common.payment.enums.PaymentGateway;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Marks fee instalments paid when an online gateway confirms a payment on a fee plan (CPO).
 *
 * <p>Razorpay's school-payment webhook branch settles its own payments. Every other confirmation
 * (Stripe, Cashfree, PhonePe, PayPal, eWay, or a Razorpay confirmation that does not arrive through
 * that branch) goes through the generic post-payment path, which activates the learner and raises
 * the invoice but leaves every {@code student_fee_payment} row unpaid. Offline and manual payments
 * are allocated by the screens that record them, so they are left alone.
 */
@Slf4j
@Service
public class OnlineInstallmentSettlement {

    @Autowired
    private FeeLedgerAllocationService feeLedgerAllocationService;

    @Autowired
    private StudentFeeAllocationLedgerRepository studentFeeAllocationLedgerRepository;

    @Autowired
    private InvoicePaymentLogMappingRepository invoicePaymentLogMappingRepository;

    @Autowired
    private PaymentLogRepository paymentLogRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    /**
     * Call once the log has turned PAID, before the invoice is generated (its lines come from the
     * instalments this payment settled). Does nothing for any other kind of payment, and nothing
     * for a payment already allocated.
     */
    public void settle(PaymentLog paymentLog) {
        if (!isOnlineFeePlanPayment(paymentLog)) {
            return;
        }
        // A payment against an invoice is settled by the invoice path.
        if (invoicePaymentLogMappingRepository.findFirstByPaymentLogId(paymentLog.getId()).isPresent()) {
            return;
        }
        if (!studentFeeAllocationLedgerRepository.findByPaymentLogId(paymentLog.getId()).isEmpty()) {
            return;
        }
        String userPlanId = paymentLog.getUserPlan().getId();
        log.info("Settling fee instalments for paymentLog={}, userPlan={}", paymentLog.getId(), userPlanId);
        feeLedgerAllocationService.allocatePayment(paymentLog.getId(),
                BigDecimal.valueOf(paymentLog.getPaymentAmount()), userPlanId);
    }

    /**
     * For a gateway that confirms inside the enrolment request (a Stripe card, say): settles once
     * that request has committed, in its own transaction, so a failure here can never undo the
     * enrolment of a learner who has already been charged. Register it before the invoice's own
     * after-commit step.
     */
    public void settleAfterCommit(PaymentLog paymentLog) {
        // The plan is read inside the new transaction: the caller may hold no open session.
        if (!isOnlineMoney(paymentLog)) {
            return;
        }
        String paymentLogId = paymentLog.getId();
        Runnable task = () -> {
            try {
                TransactionTemplate tx = new TransactionTemplate(transactionManager);
                tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                tx.executeWithoutResult(status -> paymentLogRepository.findById(paymentLogId).ifPresent(this::settle));
            } catch (Exception e) {
                log.error("Could not settle fee instalments for payment log {}: {}", paymentLogId, e.getMessage(), e);
                SentryLogger.logError(e, "Fee instalment settlement failed",
                        Map.of("payment.log.id", paymentLogId, "operation", "settleAfterCommit"));
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    private boolean isOnlineFeePlanPayment(PaymentLog paymentLog) {
        if (!isOnlineMoney(paymentLog)) {
            return false;
        }
        try {
            return paymentLog.getUserPlan() != null && paymentLog.getUserPlan().getPaymentOption() != null
                    && PaymentOptionType.CPO.name().equals(paymentLog.getUserPlan().getPaymentOption().getType());
        } catch (RuntimeException e) {
            // This runs for every online payment: an unreadable plan must not stop a confirmation.
            log.warn("Could not read the plan of payment log {}: {}", paymentLog.getId(), e.getMessage());
            return false;
        }
    }

    /** A real amount, taken by an online gateway. */
    private static boolean isOnlineMoney(PaymentLog paymentLog) {
        if (paymentLog == null || paymentLog.getPaymentAmount() == null || paymentLog.getPaymentAmount() <= 0) {
            return false;
        }
        for (PaymentGateway gateway : PaymentGateway.values()) {
            if (gateway != PaymentGateway.MANUAL && gateway.name().equalsIgnoreCase(paymentLog.getVendor())) {
                return true;
            }
        }
        return false;
    }
}

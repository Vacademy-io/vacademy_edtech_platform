package vacademy.io.admin_core_service.features.fee_management.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.fee_management.repository.StudentFeeAllocationLedgerRepository;
import vacademy.io.admin_core_service.features.invoice.repository.InvoicePaymentLogMappingRepository;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.enums.PaymentOptionType;
import vacademy.io.common.payment.enums.PaymentGateway;

import java.math.BigDecimal;

/**
 * Marks fee instalments paid when Cashfree confirms an online payment on a fee plan (CPO).
 *
 * <p>Razorpay settles these in its own school-payment webhook branch. A Cashfree confirmation goes
 * through the generic post-payment path, which activates the learner and raises the invoice but
 * leaves every {@code student_fee_payment} row unpaid.
 */
@Slf4j
@Service
public class CashfreeInstallmentSettlement {

    @Autowired
    private FeeLedgerAllocationService feeLedgerAllocationService;

    @Autowired
    private StudentFeeAllocationLedgerRepository studentFeeAllocationLedgerRepository;

    @Autowired
    private InvoicePaymentLogMappingRepository invoicePaymentLogMappingRepository;

    /**
     * Call once the log has turned PAID, before the invoice is generated (its lines come from the
     * instalments this payment settled). Does nothing for any other kind of payment.
     */
    public void settle(PaymentLog paymentLog) {
        if (paymentLog == null || !PaymentGateway.CASHFREE.name().equalsIgnoreCase(paymentLog.getVendor())) {
            return;
        }
        UserPlan userPlan = paymentLog.getUserPlan();
        if (userPlan == null || userPlan.getPaymentOption() == null
                || !PaymentOptionType.CPO.name().equals(userPlan.getPaymentOption().getType())) {
            return;
        }
        Double amount = paymentLog.getPaymentAmount();
        if (amount == null || amount <= 0) {
            return;
        }
        // A payment against an invoice is settled by the invoice path.
        if (invoicePaymentLogMappingRepository.findFirstByPaymentLogId(paymentLog.getId()).isPresent()) {
            return;
        }
        if (!studentFeeAllocationLedgerRepository.findByPaymentLogId(paymentLog.getId()).isEmpty()) {
            return;
        }
        log.info("Settling fee instalments for paymentLog={}, userPlan={}", paymentLog.getId(), userPlan.getId());
        feeLedgerAllocationService.allocatePayment(paymentLog.getId(), BigDecimal.valueOf(amount), userPlan.getId());
    }
}

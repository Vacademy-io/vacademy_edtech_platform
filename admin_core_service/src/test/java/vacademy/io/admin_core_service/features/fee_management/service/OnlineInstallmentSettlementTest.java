package vacademy.io.admin_core_service.features.fee_management.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vacademy.io.admin_core_service.features.fee_management.entity.StudentFeeAllocationLedger;
import vacademy.io.admin_core_service.features.fee_management.repository.StudentFeeAllocationLedgerRepository;
import vacademy.io.admin_core_service.features.invoice.repository.InvoicePaymentLogMappingRepository;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentOption;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OnlineInstallmentSettlementTest {

    @Mock
    private FeeLedgerAllocationService feeLedgerAllocationService;
    @Mock
    private StudentFeeAllocationLedgerRepository studentFeeAllocationLedgerRepository;
    @Mock
    private InvoicePaymentLogMappingRepository invoicePaymentLogMappingRepository;
    @Mock
    private PaymentLogRepository paymentLogRepository;
    @Mock
    private PlatformTransactionManager transactionManager;
    @InjectMocks
    private OnlineInstallmentSettlement settlement;

    private static final BigDecimal AMOUNT = BigDecimal.valueOf(5000.0);

    @AfterEach
    void clearSynchronizations() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private static PaymentLog paymentLog(String vendor, String optionType) {
        PaymentOption option = new PaymentOption();
        option.setType(optionType);
        UserPlan plan = new UserPlan();
        plan.setId("plan-1");
        plan.setPaymentOption(option);
        PaymentLog log = new PaymentLog();
        log.setId("log-1");
        log.setVendor(vendor);
        log.setPaymentAmount(5000.0);
        log.setUserPlan(plan);
        return log;
    }

    private void notYetAllocated() {
        when(invoicePaymentLogMappingRepository.findFirstByPaymentLogId("log-1")).thenReturn(Optional.empty());
        when(studentFeeAllocationLedgerRepository.findByPaymentLogId("log-1")).thenReturn(List.of());
    }

    @ParameterizedTest
    @ValueSource(strings = {"RAZORPAY", "STRIPE", "CASHFREE", "PHONEPE", "PAYPAL", "EWAY", "stripe"})
    void settlesAFeePlanPaymentFromAnyOnlineGateway(String vendor) {
        notYetAllocated();

        settlement.settle(paymentLog(vendor, "CPO"));

        verify(feeLedgerAllocationService).allocatePayment("log-1", AMOUNT, "plan-1");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"MANUAL", "OFFLINE", "FREE", ""})
    void leavesOfflineAndManualPaymentsToTheScreensThatRecordThem(String vendor) {
        settlement.settle(paymentLog(vendor, "CPO"));

        verifyNoInteractions(feeLedgerAllocationService);
    }

    @Test
    void ignoresOtherPlanTypes() {
        settlement.settle(paymentLog("STRIPE", "ONE_TIME"));
        settlement.settle(paymentLog("CASHFREE", "SUBSCRIPTION"));
        settlement.settleAfterCommit(paymentLog("MANUAL", "CPO"));

        verifyNoInteractions(feeLedgerAllocationService, transactionManager);
    }

    @Test
    void doesNotAllocateTheSamePaymentTwice() {
        when(invoicePaymentLogMappingRepository.findFirstByPaymentLogId("log-1")).thenReturn(Optional.empty());
        when(studentFeeAllocationLedgerRepository.findByPaymentLogId("log-1"))
                .thenReturn(List.of(new StudentFeeAllocationLedger()));

        settlement.settle(paymentLog("RAZORPAY", "CPO"));

        verify(feeLedgerAllocationService, never()).allocatePayment("log-1", AMOUNT, "plan-1");
    }

    @Test
    void waitsForTheEnrolmentToCommit_andAFailureNeverReachesIt() {
        PaymentLog log = paymentLog("STRIPE", "CPO");
        TransactionSynchronizationManager.initSynchronization();

        settlement.settleAfterCommit(log);

        verifyNoInteractions(feeLedgerAllocationService);

        notYetAllocated();
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(paymentLogRepository.findById("log-1")).thenReturn(Optional.of(log));
        doThrow(new IllegalStateException("boom")).when(feeLedgerAllocationService)
                .allocatePayment("log-1", AMOUNT, "plan-1");

        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

        verify(feeLedgerAllocationService).allocatePayment("log-1", AMOUNT, "plan-1");
    }
}

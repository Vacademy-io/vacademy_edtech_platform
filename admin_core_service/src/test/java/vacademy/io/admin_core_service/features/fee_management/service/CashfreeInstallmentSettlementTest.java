package vacademy.io.admin_core_service.features.fee_management.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.fee_management.entity.StudentFeeAllocationLedger;
import vacademy.io.admin_core_service.features.fee_management.repository.StudentFeeAllocationLedgerRepository;
import vacademy.io.admin_core_service.features.invoice.repository.InvoicePaymentLogMappingRepository;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentOption;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CashfreeInstallmentSettlementTest {

    @Mock
    private FeeLedgerAllocationService feeLedgerAllocationService;
    @Mock
    private StudentFeeAllocationLedgerRepository studentFeeAllocationLedgerRepository;
    @Mock
    private InvoicePaymentLogMappingRepository invoicePaymentLogMappingRepository;
    @InjectMocks
    private CashfreeInstallmentSettlement settlement;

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

    @Test
    void settlesAFeePlanPayment() {
        when(invoicePaymentLogMappingRepository.findFirstByPaymentLogId("log-1")).thenReturn(Optional.empty());
        when(studentFeeAllocationLedgerRepository.findByPaymentLogId("log-1")).thenReturn(List.of());

        settlement.settle(paymentLog("CASHFREE", "CPO"));

        verify(feeLedgerAllocationService).allocatePayment("log-1", BigDecimal.valueOf(5000.0), "plan-1");
    }

    @Test
    void doesNotAllocateTheSamePaymentTwice() {
        when(invoicePaymentLogMappingRepository.findFirstByPaymentLogId("log-1")).thenReturn(Optional.empty());
        when(studentFeeAllocationLedgerRepository.findByPaymentLogId("log-1"))
                .thenReturn(List.of(new StudentFeeAllocationLedger()));

        settlement.settle(paymentLog("CASHFREE", "CPO"));

        verify(feeLedgerAllocationService, never()).allocatePayment("log-1", BigDecimal.valueOf(5000.0), "plan-1");
    }

    @Test
    void ignoresOtherGatewaysAndOtherPlanTypes() {
        settlement.settle(paymentLog("RAZORPAY", "CPO"));
        settlement.settle(paymentLog("CASHFREE", "ONE_TIME"));

        verifyNoInteractions(feeLedgerAllocationService);
    }
}

package vacademy.io.admin_core_service.features.fee_management.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.fee_management.entity.StudentFeeAllocationLedger;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Which allocation a receipt reads its payment mode and transaction id from. */
class ReceiptAllocationTest {

    private static StudentFeeAllocationLedger row(String paymentLogId, String type, String remarks) {
        StudentFeeAllocationLedger row = new StudentFeeAllocationLedger();
        row.setPaymentLogId(paymentLogId);
        row.setAllocationType(type);
        row.setRemarks(remarks);
        return row;
    }

    private final List<StudentFeeAllocationLedger> ofBill = List.of(
            row("pay-1", "PAYMENT", "Mode: Cash | Txn ID: FIRST-1"),
            row("pay-2", "PAYMENT", "Mode: Cheque | Txn ID: CHQ-2"),
            row("pay-2", "REFUND", "Refund r-1"));

    @Test
    void aReceiptThatNamesItsPaymentReadsThatPaymentNotTheBillsFirst() {
        assertEquals("Mode: Cheque | Txn ID: CHQ-2", FeeTrackingService.receiptAllocation(ofBill, "pay-2").getRemarks());
        assertEquals("Mode: Cash | Txn ID: FIRST-1", FeeTrackingService.receiptAllocation(ofBill, "pay-1").getRemarks());
    }

    @Test
    void aNamedPaymentWithNoAllocationOnTheBillLendsNothing() {
        assertNull(FeeTrackingService.receiptAllocation(ofBill, "pay-9"));
        assertNull(FeeTrackingService.receiptAllocation(null, "pay-1"));
    }

    @Test
    void aReceiptThatNamesNoPaymentReadsTheFirstStandingAllocationAsBefore() {
        assertEquals("pay-1", FeeTrackingService.receiptAllocation(ofBill, null).getPaymentLogId());
        assertEquals("pay-1", FeeTrackingService.receiptAllocation(ofBill, " ").getPaymentLogId());
        List<StudentFeeAllocationLedger> firstVoided = List.of(
                row("pay-1", "VOIDED", "Mode: Cash | Txn ID: FIRST-1"),
                row("pay-0", "BOUNCE_REVERSAL", "Mode: Cheque | Txn ID: X"),
                row("pay-2", "PAYMENT", "Mode: Cheque | Txn ID: CHQ-2"));
        assertEquals("pay-2", FeeTrackingService.receiptAllocation(firstVoided, null).getPaymentLogId());
    }

    @Test
    void aNamedPaymentIsReadEvenAfterItWasVoided() {
        List<StudentFeeAllocationLedger> voided = List.of(row("pay-1", "VOIDED", "Mode: Cash | Txn ID: FIRST-1"));
        assertEquals("pay-1", FeeTrackingService.receiptAllocation(voided, "pay-1").getPaymentLogId());
    }
}

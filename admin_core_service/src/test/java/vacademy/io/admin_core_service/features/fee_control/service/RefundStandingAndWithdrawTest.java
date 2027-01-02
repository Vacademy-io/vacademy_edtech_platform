package vacademy.io.admin_core_service.features.fee_control.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.fee_control.entity.FeeRefund;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Where a payment stands in one word, and how a withdrawn request is told from a rejected one. */
class RefundStandingAndWithdrawTest {

    private static BigDecimal n(String value) {
        return new BigDecimal(value);
    }

    @Test
    void aPaymentStandsAsReturnedRefundedPartlyRefundedPendingOrNone() {
        assertEquals("NONE", RefundMath.stateOf(false, n("1000"), BigDecimal.ZERO, BigDecimal.ZERO));
        assertEquals("NONE", RefundMath.stateOf(false, n("1000"), null, null));
        assertEquals("REFUND_PENDING", RefundMath.stateOf(false, n("1000"), BigDecimal.ZERO, n("200")));
        assertEquals("PARTLY_REFUNDED", RefundMath.stateOf(false, n("1000"), n("200"), BigDecimal.ZERO));
        // Part refunded with more asked for is still "partly refunded"; the pending amount says the rest.
        assertEquals("PARTLY_REFUNDED", RefundMath.stateOf(false, n("1000"), n("200"), n("300")));
        assertEquals("REFUNDED", RefundMath.stateOf(false, n("1000"), n("1000.00"), BigDecimal.ZERO));
        assertEquals("RETURNED", RefundMath.stateOf(true, n("1000"), BigDecimal.ZERO, BigDecimal.ZERO));
    }

    @Test
    void aWithdrawnRequestIsARejectedOneWhoseNoteSaysSo() {
        FeeRefund refund = new FeeRefund();
        refund.setStatus(FeeRefund.REJECTED);
        refund.setDecisionNote(FeeRefund.WITHDRAWN_NOTE + ": wrong amount");
        assertTrue(refund.isWithdrawn());
        refund.setDecisionNote(FeeRefund.WITHDRAWN_NOTE);
        assertTrue(refund.isWithdrawn());
        refund.setDecisionNote("not due");
        assertFalse(refund.isWithdrawn());
        refund.setDecisionNote(null);
        assertFalse(refund.isWithdrawn());
        // Only a rejected row: the note alone says nothing.
        refund.setStatus(FeeRefund.REQUESTED);
        refund.setDecisionNote(FeeRefund.WITHDRAWN_NOTE);
        assertFalse(refund.isWithdrawn());
    }
}

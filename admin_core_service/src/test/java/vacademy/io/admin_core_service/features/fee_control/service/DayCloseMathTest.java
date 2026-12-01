package vacademy.io.admin_core_service.features.fee_control.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.fee_control.service.DayCloseMath.Expected;
import vacademy.io.admin_core_service.features.fee_control.service.DayCloseMath.ModeTotal;
import vacademy.io.admin_core_service.features.fee_control.service.DayCloseMath.Payment;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The figures of a day close. */
class DayCloseMathTest {

    private static Payment paid(String id, String amount, String mode) {
        return new Payment(id, null, new BigDecimal(amount), mode, "INR");
    }

    private static ModeTotal total(Expected expected, String mode) {
        return expected.totals().stream().filter(t -> t.mode().equals(mode)).findFirst().orElseThrow();
    }

    @Test
    void anEmptyDayExpectsNothing() {
        Expected expected = DayCloseMath.expected(List.of());
        assertTrue(expected.totals().isEmpty());
        assertEquals(new BigDecimal("0.00"), expected.totalAmount());
        assertEquals(new BigDecimal("0.00"), expected.expectedCash());
        assertEquals(0, expected.paymentCount());
        assertTrue(expected.currencies().isEmpty());
    }

    @Test
    void paymentsAreTotalledAndCountedPerMode() {
        Expected expected = DayCloseMath.expected(List.of(
                paid("1", "1000", "CASH"), paid("2", "250.50", "cash"), paid("3", "700", "UPI"),
                paid("4", "300", "CHEQUE"), paid("5", "49.50", " upi ")));
        assertEquals(List.of("CASH", "CHEQUE", "UPI"), expected.totals().stream().map(ModeTotal::mode).toList());
        assertEquals(new BigDecimal("1250.50"), total(expected, "CASH").amount());
        assertEquals(2, total(expected, "CASH").count());
        assertEquals(new BigDecimal("749.50"), total(expected, "UPI").amount());
        assertEquals(2, total(expected, "UPI").count());
        assertEquals(new BigDecimal("300.00"), total(expected, "CHEQUE").amount());
        assertEquals(new BigDecimal("2300.00"), expected.totalAmount());
        assertEquals(5, expected.paymentCount());
        assertEquals(new BigDecimal("1250.50"), expected.expectedCash());
        assertEquals(List.of("INR"), expected.currencies());
    }

    @Test
    void paymentsRecordedWithoutAModeHaveTheirOwnBucketListedLast() {
        Expected expected = DayCloseMath.expected(List.of(
                paid("1", "500", null), paid("2", "100", "  "), paid("3", "40", "UPI"), paid("4", "60", "CASH")));
        assertEquals(List.of("CASH", "UPI", DayCloseMath.NOT_SET), expected.totals().stream().map(ModeTotal::mode).toList());
        assertEquals(new BigDecimal("600.00"), total(expected, DayCloseMath.NOT_SET).amount());
        assertEquals(2, total(expected, DayCloseMath.NOT_SET).count());
        // Money with no mode is not assumed to be cash.
        assertEquals(new BigDecimal("60.00"), expected.expectedCash());
        assertEquals(new BigDecimal("700.00"), expected.totalAmount());
    }

    @Test
    void aPaymentStoredAsSeveralRowsCountsOnceAndAddsEveryRow() {
        Expected expected = DayCloseMath.expected(List.of(
                new Payment("a", "group-1", new BigDecimal("600"), "CASH", "INR"),
                new Payment("b", "group-1", new BigDecimal("400"), "CASH", "INR"),
                paid("c", "50", "CASH")));
        assertEquals(new BigDecimal("1050.00"), total(expected, "CASH").amount());
        assertEquals(2, total(expected, "CASH").count());
        assertEquals(2, expected.paymentCount());
    }

    @Test
    void theModeTotalsAlwaysAddUpToTheDayTotal() {
        Expected expected = DayCloseMath.expected(List.of(
                paid("1", "0.10", "CASH"), paid("2", "0.20", "UPI"), paid("3", "0.30", null),
                new Payment("4", null, null, "CASH", null)));
        BigDecimal sum = expected.totals().stream().map(ModeTotal::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, sum.compareTo(expected.totalAmount()));
        assertEquals(new BigDecimal("0.60"), expected.totalAmount());
        assertEquals(4, expected.paymentCount());
    }

    @Test
    void varianceIsCountedMinusExpectedCash() {
        assertEquals(new BigDecimal("0.00"), DayCloseMath.variance(new BigDecimal("1250.5"), new BigDecimal("1250.50")));
        assertEquals(new BigDecimal("-50.50"), DayCloseMath.variance(new BigDecimal("1200"), new BigDecimal("1250.50")));
        assertEquals(new BigDecimal("20.00"), DayCloseMath.variance(new BigDecimal("1270.50"), new BigDecimal("1250.50")));
        assertEquals(new BigDecimal("75.00"), DayCloseMath.variance(new BigDecimal("75"), null));
        assertNull(DayCloseMath.variance(null, new BigDecimal("1250.50")));
    }
}

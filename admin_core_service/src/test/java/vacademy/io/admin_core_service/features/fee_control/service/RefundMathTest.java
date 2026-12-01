package vacademy.io.admin_core_service.features.fee_control.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The arithmetic of a refund: the balance that can still go back and the bills that reopen. */
class RefundMathTest {

    private static BigDecimal n(String value) {
        return new BigDecimal(value);
    }

    private static RefundMath.OnBill bill(String id, String amount, int dueInDays) {
        return new RefundMath.OnBill(id, n(amount), LocalDate.of(2026, 1, 1).plusDays(dueInDays));
    }

    @Test
    void theBalanceIsThePaymentLessWhatWentBackAndWhatIsReserved() {
        assertEquals(n("1000.00"), RefundMath.refundable(n("1000"), null, null));
        assertEquals(n("600.00"), RefundMath.refundable(n("1000"), n("400"), n("0")));
        assertEquals(n("350.00"), RefundMath.refundable(n("1000"), n("400"), n("250")));
        assertEquals(n("0.00"), RefundMath.refundable(n("1000"), n("700"), n("400")));
    }

    @Test
    void aRefundMustBePositiveAndWithinTheBalance() {
        assertNull(RefundMath.amountRefusal(n("600"), n("600")));
        assertNull(RefundMath.amountRefusal(n("0.01"), n("600")));
        assertNotNull(RefundMath.amountRefusal(null, n("600")));
        assertNotNull(RefundMath.amountRefusal(n("0"), n("600")));
        assertNotNull(RefundMath.amountRefusal(n("-5"), n("600")));
        assertNotNull(RefundMath.amountRefusal(n("10.001"), n("600")));
        String over = RefundMath.amountRefusal(n("600.01"), n("600"));
        assertNotNull(over);
        assertTrue(over.contains("600.00"), over);
        assertTrue(RefundMath.amountRefusal(n("1"), n("0")).contains("Nothing is left"));
    }

    @Test
    void whatIsOnNoBillIsThePaymentLessItsBillsLessWhatAlreadyWentBackFromThere() {
        // 1500 paid, 1000 on bills, nothing refunded: 500 is on no bill.
        assertEquals(n("500.00"), RefundMath.offBillsLeft(n("1500"), n("1000"), n("0"), n("0")));
        // 300 of it refunded since.
        assertEquals(n("200.00"), RefundMath.offBillsLeft(n("1500"), n("1000"), n("0"), n("300")));
        // A further 400 refunded off the bills (600 left on them): still 200 on no bill.
        assertEquals(n("200.00"), RefundMath.offBillsLeft(n("1500"), n("600"), n("400"), n("700")));
        // Fully on bills: nothing off them, whatever was refunded.
        assertEquals(n("0.00"), RefundMath.offBillsLeft(n("1000"), n("600"), n("400"), n("400")));
    }

    @Test
    void byDefaultTheLatestDueBillReopensFirst() {
        List<RefundMath.OnBill> bills = List.of(bill("first", "1000", 0), bill("second", "1000", 30), bill("third", "500", 60));
        RefundMath.Split split = RefundMath.defaultSplit(n("1200"), n("0"), bills);
        assertEquals(List.of("third", "second"), new ArrayList<>(split.fromBills().keySet()));
        assertEquals(n("500.00"), split.fromBills().get("third"));
        assertEquals(n("700.00"), split.fromBills().get("second"));
        assertEquals(n("0.00"), split.offBills());
    }

    @Test
    void byDefaultWhatIsOnNoBillGoesBeforeAnyBill() {
        List<RefundMath.OnBill> bills = List.of(bill("first", "1000", 0));
        RefundMath.Split small = RefundMath.defaultSplit(n("300"), n("500"), bills);
        assertTrue(small.fromBills().isEmpty());
        assertEquals(n("300.00"), small.offBills());

        RefundMath.Split large = RefundMath.defaultSplit(n("800"), n("500"), bills);
        assertEquals(n("500.00"), large.offBills());
        assertEquals(n("300.00"), large.fromBills().get("first"));
    }

    @Test
    void aFullRefundTakesEverythingAndMoreIsRefused() {
        List<RefundMath.OnBill> bills = List.of(bill("first", "1000", 0), bill("second", "500", 30));
        RefundMath.Split all = RefundMath.defaultSplit(n("1500"), n("0"), bills);
        assertEquals(n("1000.00"), all.fromBills().get("first"));
        assertEquals(n("500.00"), all.fromBills().get("second"));
        assertThrows(IllegalArgumentException.class, () -> RefundMath.defaultSplit(n("1500.01"), n("0"), bills));
    }

    @Test
    void chosenBillsTakeWhatWasAskedOfThem() {
        List<RefundMath.OnBill> bills = List.of(bill("first", "1000", 0), bill("second", "1000", 30));
        Map<String, BigDecimal> chosen = new LinkedHashMap<>();
        chosen.put("first", n("400"));
        RefundMath.Split split = RefundMath.chosenSplit(n("400"), chosen, n("0"), bills);
        assertEquals(n("400.00"), split.fromBills().get("first"));
        assertEquals(1, split.fromBills().size());
        assertEquals(n("0.00"), split.offBills());

        // Part on a bill, the rest out of what is on no bill.
        RefundMath.Split mixed = RefundMath.chosenSplit(n("600"), chosen, n("200"), bills);
        assertEquals(n("200.00"), mixed.offBills());
    }

    @Test
    void aChoiceThatDoesNotAddUpIsRefused() {
        List<RefundMath.OnBill> bills = List.of(bill("first", "1000", 0));
        // more than the payment has on the bill
        assertThrows(IllegalArgumentException.class,
                () -> RefundMath.chosenSplit(n("1200"), Map.of("first", n("1200")), n("0"), bills));
        // a bill the payment did not pay
        assertThrows(IllegalArgumentException.class,
                () -> RefundMath.chosenSplit(n("100"), Map.of("other", n("100")), n("0"), bills));
        // bills add up to more than the refund
        assertThrows(IllegalArgumentException.class,
                () -> RefundMath.chosenSplit(n("100"), Map.of("first", n("300")), n("0"), bills));
        // bills add up to less and nothing is on no bill to cover the rest
        assertThrows(IllegalArgumentException.class,
                () -> RefundMath.chosenSplit(n("500"), Map.of("first", n("300")), n("0"), bills));
        // a zero share
        assertThrows(IllegalArgumentException.class,
                () -> RefundMath.chosenSplit(n("100"), Map.of("first", n("0")), n("0"), bills));
    }

    @Test
    void aBillIsDueAgainByWhatWasTakenOffIt() {
        assertEquals("PENDING", RefundMath.statusAfter("PAID", n("0"), n("1000")));
        assertEquals("PARTIAL_PAID", RefundMath.statusAfter("PAID", n("600"), n("1000")));
        assertEquals("PAID", RefundMath.statusAfter("PAID", n("1000"), n("1000")));
        assertEquals("OVERDUE", RefundMath.statusAfter("OVERDUE", n("0"), n("1000")));
        assertEquals("WAIVED", RefundMath.statusAfter("WAIVED", n("0"), n("1000")));
        assertEquals("PAID", RefundMath.statusAfter("PAID", n("0"), n("0")));
    }
}

package vacademy.io.admin_core_service.features.fee_control.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The arithmetic of a refund: how much of a payment can still go back, and which bills reopen. */
public final class RefundMath {

    private RefundMath() {
    }

    /** What one payment still has standing on one bill. */
    public record OnBill(String billId, BigDecimal allocated, LocalDate dueDate) {
    }

    /**
     * How a refund comes out of a payment: {@code fromBills} (bill id to amount, in the order
     * taken) become due again; {@code offBills} is the part of the payment that was never on a
     * bill, or sits on a plan or an invoice instead.
     */
    public record Split(Map<String, BigDecimal> fromBills, BigDecimal offBills) {
    }

    /**
     * What can still be refunded: the payment, less the refunds already completed and (with
     * {@code reserved}) the ones requested or approved and not yet completed. Never below zero.
     */
    public static BigDecimal refundable(BigDecimal paymentAmount, BigDecimal completed, BigDecimal reserved) {
        BigDecimal left = nz(paymentAmount).subtract(nz(completed)).subtract(nz(reserved));
        return money(left.max(BigDecimal.ZERO));
    }

    /** Why {@code amount} cannot be refunded out of {@code refundable}, or null. */
    public static String amountRefusal(BigDecimal amount, BigDecimal refundable) {
        if (amount == null || amount.signum() <= 0) {
            return "Enter a refund amount above zero.";
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            return "The refund amount can have at most two decimal places.";
        }
        if (amount.compareTo(nz(refundable)) > 0) {
            return nz(refundable).signum() == 0
                    ? "Nothing is left to refund on this payment."
                    : "At most " + money(refundable).toPlainString() + " can still be refunded on this payment.";
        }
        return null;
    }

    /**
     * The part of a payment that is on no bill and has not gone back yet.
     *
     * @param onBillsNow          what the payment has standing on bills now
     * @param refundedFromBills   what earlier refunds took off bills
     * @param completedRefunds    every completed refund of the payment
     */
    public static BigDecimal offBillsLeft(BigDecimal paymentAmount, BigDecimal onBillsNow,
            BigDecimal refundedFromBills, BigDecimal completedRefunds) {
        BigDecimal neverOnBills = nz(paymentAmount).subtract(nz(onBillsNow)).subtract(nz(refundedFromBills));
        BigDecimal refundedOffBills = nz(completedRefunds).subtract(nz(refundedFromBills));
        return money(neverOnBills.subtract(refundedOffBills).max(BigDecimal.ZERO));
    }

    /**
     * With no bills chosen: the part that is on no bill goes first, then the bills the payment
     * paid, the one due latest first.
     *
     * @throws IllegalArgumentException when the payment does not hold {@code amount}
     */
    public static Split defaultSplit(BigDecimal amount, BigDecimal offBillsLeft, List<OnBill> onBills) {
        BigDecimal left = money(amount);
        BigDecimal off = left.min(nz(offBillsLeft)).max(BigDecimal.ZERO);
        left = left.subtract(off);
        Map<String, BigDecimal> fromBills = new LinkedHashMap<>();
        List<OnBill> newestFirst = new ArrayList<>(onBills);
        newestFirst.sort(Comparator.comparing(OnBill::dueDate, Comparator.nullsFirst(Comparator.naturalOrder()))
                .reversed().thenComparing(OnBill::billId));
        for (OnBill bill : newestFirst) {
            if (left.signum() <= 0) {
                break;
            }
            BigDecimal take = left.min(nz(bill.allocated()));
            if (take.signum() > 0) {
                fromBills.put(bill.billId(), money(take));
                left = left.subtract(take);
            }
        }
        if (left.signum() > 0) {
            throw new IllegalArgumentException("The payment does not hold this amount any more.");
        }
        return new Split(fromBills, money(off));
    }

    /**
     * With bills chosen: each takes what was asked of it, no more than the payment has standing
     * on it; whatever of the refund is not put on a bill must fit in the part that is on none.
     *
     * @throws IllegalArgumentException with a plain message when the choice does not add up
     */
    public static Split chosenSplit(BigDecimal amount, Map<String, BigDecimal> chosen, BigDecimal offBillsLeft,
            List<OnBill> onBills) {
        Map<String, BigDecimal> standing = new LinkedHashMap<>();
        for (OnBill bill : onBills) {
            standing.merge(bill.billId(), nz(bill.allocated()), BigDecimal::add);
        }
        Map<String, BigDecimal> fromBills = new LinkedHashMap<>();
        BigDecimal onChosen = BigDecimal.ZERO;
        for (Map.Entry<String, BigDecimal> entry : chosen.entrySet()) {
            BigDecimal ask = entry.getValue();
            if (ask == null || ask.signum() <= 0) {
                throw new IllegalArgumentException("Each bill to reopen needs an amount above zero.");
            }
            BigDecimal has = standing.get(entry.getKey());
            if (has == null) {
                throw new IllegalArgumentException("This payment did not pay one of the chosen bills.");
            }
            if (ask.compareTo(has) > 0) {
                throw new IllegalArgumentException("This payment has only " + money(has).toPlainString()
                        + " on one of the chosen bills.");
            }
            fromBills.put(entry.getKey(), money(ask));
            onChosen = onChosen.add(ask);
        }
        BigDecimal off = money(amount).subtract(onChosen);
        if (off.signum() < 0) {
            throw new IllegalArgumentException("The bills chosen add up to more than the refund.");
        }
        if (off.compareTo(nz(offBillsLeft)) > 0) {
            throw new IllegalArgumentException("The bills chosen add up to less than the refund. "
                    + "Choose bills for the whole amount, or leave the choice empty.");
        }
        return new Split(fromBills, money(off));
    }

    /** A bill's status once {@code paid} is what is left on it. WAIVED and OVERDUE are owned elsewhere. */
    public static String statusAfter(String current, BigDecimal paid, BigDecimal expected) {
        if ("WAIVED".equals(current) || "OVERDUE".equals(current)) {
            return current;
        }
        if (nz(expected).signum() == 0) {
            return "PAID";
        }
        if (nz(paid).signum() == 0) {
            return "PENDING";
        }
        return nz(paid).compareTo(expected) >= 0 ? "PAID" : "PARTIAL_PAID";
    }

    static BigDecimal money(BigDecimal value) {
        return nz(value).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    /**
     * Where a payment stands, as one word: RETURNED when it came back unpaid; REFUNDED when
     * everything has been refunded; PARTLY_REFUNDED when some has; REFUND_PENDING when a refund
     * is only asked for or approved; NONE otherwise.
     */
    public static String stateOf(boolean returned, BigDecimal paymentAmount, BigDecimal completed, BigDecimal open) {
        if (returned) {
            return "RETURNED";
        }
        BigDecimal done = completed == null ? BigDecimal.ZERO : completed;
        if (done.signum() > 0) {
            return paymentAmount != null && done.compareTo(paymentAmount) >= 0 ? "REFUNDED" : "PARTLY_REFUNDED";
        }
        return open != null && open.signum() > 0 ? "REFUND_PENDING" : "NONE";
    }
}

package vacademy.io.admin_core_service.features.fee_control.service;

import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** The figures of a day close: what was collected per payment mode, and the cash difference. */
public final class DayCloseMath {

    /** The bucket of payments recorded without a mode. */
    public static final String NOT_SET = "NOT_SET";
    public static final String CASH = "CASH";

    private DayCloseMath() {
    }

    /** One paid row of the day. {@code groupId} joins the rows of a payment stored per course. */
    public record Payment(String id, String groupId, BigDecimal amount, String mode, String currency) {
    }

    public record ModeTotal(String mode, BigDecimal amount, int count) {
    }

    public record Expected(List<ModeTotal> totals, BigDecimal totalAmount, int paymentCount,
                           BigDecimal expectedCash, List<String> currencies) {
    }

    /**
     * Totals and counts per mode, modes in alphabetical order with {@link #NOT_SET} last. A
     * payment stored as several rows counts once, in each mode it has a row in.
     */
    public static Expected expected(Collection<Payment> paid) {
        Map<String, BigDecimal> amounts = new TreeMap<>();
        Map<String, Set<String>> payments = new TreeMap<>();
        Set<String> all = new HashSet<>();
        Set<String> currencies = new TreeSet<>();
        BigDecimal total = BigDecimal.ZERO;
        for (Payment payment : paid) {
            String mode = modeOf(payment.mode());
            BigDecimal amount = payment.amount() == null ? BigDecimal.ZERO : payment.amount();
            String key = StringUtils.hasText(payment.groupId()) ? payment.groupId() : payment.id();
            amounts.merge(mode, amount, BigDecimal::add);
            payments.computeIfAbsent(mode, m -> new HashSet<>()).add(key);
            all.add(key);
            total = total.add(amount);
            if (StringUtils.hasText(payment.currency())) {
                currencies.add(payment.currency().trim().toUpperCase(Locale.ROOT));
            }
        }
        List<ModeTotal> totals = new ArrayList<>();
        for (Map.Entry<String, BigDecimal> entry : amounts.entrySet()) {
            if (!NOT_SET.equals(entry.getKey())) {
                totals.add(new ModeTotal(entry.getKey(), money(entry.getValue()), payments.get(entry.getKey()).size()));
            }
        }
        if (amounts.containsKey(NOT_SET)) {
            totals.add(new ModeTotal(NOT_SET, money(amounts.get(NOT_SET)), payments.get(NOT_SET).size()));
        }
        return new Expected(totals, money(total), all.size(),
                money(amounts.getOrDefault(CASH, BigDecimal.ZERO)), new ArrayList<>(currencies));
    }

    /** Counted minus expected cash: negative when cash is short. Null when nothing was counted. */
    public static BigDecimal variance(BigDecimal countedCash, BigDecimal expectedCash) {
        if (countedCash == null) {
            return null;
        }
        return money(countedCash.subtract(expectedCash == null ? BigDecimal.ZERO : expectedCash));
    }

    static String modeOf(String mode) {
        return StringUtils.hasText(mode) ? mode.trim().toUpperCase(Locale.ROOT) : NOT_SET;
    }

    static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}

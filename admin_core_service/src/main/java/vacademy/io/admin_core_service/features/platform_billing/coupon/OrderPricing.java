package vacademy.io.admin_core_service.features.platform_billing.coupon;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What one purchase costs before GST: its lines (a plan or pages, and the one-time setup
 * charge) and what a coupon takes off each. Pure: the caller supplies the coupon, how often it
 * was redeemed, and whether this account already used it. Amounts are paise.
 *
 * <p>A plan or pages line never drops below {@link #MIN_LINE_MINOR} (Razorpay and the plans
 * service need something to charge); the setup line may go to zero (waived), and is then left
 * off the payment.
 */
public final class OrderPricing {

    public static final long MIN_LINE_MINOR = 100;

    public enum Kind { PLAN, PAGES, SETUP }

    /** Why a code did not apply; null reason = it applied. */
    public enum Refusal {
        NOT_FOUND("That coupon code does not exist."),
        INACTIVE("That coupon is no longer available."),
        NOT_STARTED("That coupon is not valid yet."),
        EXPIRED("That coupon has expired."),
        WRONG_PRODUCT("That coupon is not valid for this product."),
        NOT_FOR_THIS("That coupon does not apply to this purchase."),
        MIN_ORDER("This purchase is below the coupon's minimum order."),
        USED_UP("That coupon has been fully used."),
        ALREADY_USED("This account has already used that coupon.");

        public final String message;

        Refusal(String message) {
            this.message = message;
        }
    }

    public record Line(Kind kind, String label, long baseMinor) {
    }

    public record PricedLine(Kind kind, String label, long listMinor, long discountMinor) {
        public long baseMinor() {
            return listMinor - discountMinor;
        }
    }

    /**
     * @param coupon     the coupon that applied, or null
     * @param refusal    why the code given did not apply (null when it applied or none was given)
     */
    public record Result(List<PricedLine> lines, PlatformCoupon coupon, Refusal refusal) {
        public long listMinor() {
            return lines.stream().mapToLong(PricedLine::listMinor).sum();
        }

        public long discountMinor() {
            return lines.stream().mapToLong(PricedLine::discountMinor).sum();
        }

        public long baseMinor() {
            return listMinor() - discountMinor();
        }

        public PricedLine line(Kind kind) {
            return lines.stream().filter(l -> l.kind() == kind).findFirst().orElse(null);
        }

        public long discountOn(Kind kind) {
            PricedLine l = line(kind);
            return l == null ? 0 : l.discountMinor();
        }
    }

    private OrderPricing() {
    }

    public static String normalize(String code) {
        return code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * @param productKey      the workspace's product (evalezy)
     * @param planKey         the website plan key being bought, or null for pages
     * @param redeemedCount   times the coupon has been redeemed (paid) by anyone
     * @param redeemedByThis  this account already redeemed it
     */
    public static Result price(List<Line> lines, PlatformCoupon coupon, boolean codeGiven, String productKey,
            String planKey, long redeemedCount, boolean redeemedByThis, Instant now) {
        List<PricedLine> plain = lines.stream().filter(l -> l.baseMinor() > 0)
                .map(l -> new PricedLine(l.kind(), l.label(), l.baseMinor(), 0)).toList();
        if (!codeGiven) {
            return new Result(plain, null, null);
        }
        Refusal refusal = check(coupon, lines, productKey, planKey, redeemedCount, redeemedByThis, now);
        if (refusal != null) {
            return new Result(plain, null, refusal);
        }
        List<PricedLine> eligible = new ArrayList<>();
        for (PricedLine l : plain) {
            if (applies(coupon, l.kind(), planKey)) eligible.add(l);
        }
        long[] off = coupon.isPercent() ? percentOff(coupon, eligible) : flatOff(coupon, eligible);
        List<PricedLine> out = new ArrayList<>();
        for (PricedLine l : plain) {
            int i = eligible.indexOf(l);
            out.add(i < 0 ? l : new PricedLine(l.kind(), l.label(), l.listMinor(), off[i]));
        }
        return new Result(out, coupon, null);
    }

    static Refusal check(PlatformCoupon c, List<Line> lines, String productKey, String planKey, long redeemedCount,
            boolean redeemedByThis, Instant now) {
        if (c == null) return Refusal.NOT_FOUND;
        if (!c.active()) return Refusal.INACTIVE;
        if (now.isBefore(c.startsAt())) return Refusal.NOT_STARTED;
        if (!now.isBefore(c.endsAt())) return Refusal.EXPIRED;
        if (c.productKey() != null && !c.productKey().equalsIgnoreCase(productKey == null ? "" : productKey)) {
            return Refusal.WRONG_PRODUCT;
        }
        boolean any = lines.stream().anyMatch(l -> l.baseMinor() > 0 && applies(c, l.kind(), planKey));
        if (!any) return Refusal.NOT_FOR_THIS;
        if (c.minOrderInr() != null) {
            long list = lines.stream().mapToLong(Line::baseMinor).sum();
            if (BigDecimal.valueOf(list).compareTo(c.minOrderInr().movePointRight(2)) < 0) return Refusal.MIN_ORDER;
        }
        if (c.maxRedemptions() != null && redeemedCount >= c.maxRedemptions()) return Refusal.USED_UP;
        if (c.oncePerAccount() && redeemedByThis) return Refusal.ALREADY_USED;
        return null;
    }

    /**
     * Does the coupon take anything off this kind of line? A coupon limited to some plans works only
     * on a purchase of one of them; its setup and pages parts follow the same limit for a plan purchase.
     */
    static boolean applies(PlatformCoupon c, Kind kind, String planKey) {
        boolean planAllowed = c.planKeys() == null || c.planKeys().isEmpty()
                || (planKey != null && c.planKeys().stream().anyMatch(k -> k.equalsIgnoreCase(planKey)));
        return switch (kind) {
            case PLAN -> c.appliesPlans() && planAllowed;
            case PAGES -> c.appliesPages();
            case SETUP -> c.appliesSetup() && (planKey == null || planAllowed);
        };
    }

    /** The most a line can lose: down to Re 1 for a plan or pages, to nothing for the setup charge. */
    static long maxOff(PricedLine l) {
        return l.kind() == Kind.SETUP ? l.listMinor() : Math.max(0, l.listMinor() - MIN_LINE_MINOR);
    }

    static long[] percentOff(PlatformCoupon c, List<PricedLine> lines) {
        long[] off = new long[lines.size()];
        for (int i = 0; i < lines.size(); i++) {
            long want = BigDecimal.valueOf(lines.get(i).listMinor()).multiply(c.discountValue())
                    .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).longValue();
            off[i] = Math.min(maxOff(lines.get(i)), want);
        }
        return off;
    }

    /** A flat amount is spread over the lines it applies to, in proportion to what each can lose. */
    static long[] flatOff(PlatformCoupon c, List<PricedLine> lines) {
        long[] off = new long[lines.size()];
        long room = 0;
        for (PricedLine l : lines) room += maxOff(l);
        long flat = c.discountValue().movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValue();
        long total = Math.min(flat, room);
        if (total <= 0 || room <= 0) return off;
        long given = 0;
        int largest = 0;
        for (int i = 0; i < lines.size(); i++) {
            off[i] = BigDecimal.valueOf(total).multiply(BigDecimal.valueOf(maxOff(lines.get(i))))
                    .divide(BigDecimal.valueOf(room), 0, RoundingMode.DOWN).longValue();
            given += off[i];
            if (maxOff(lines.get(i)) > maxOff(lines.get(largest))) largest = i;
        }
        off[largest] = Math.min(maxOff(lines.get(largest)), off[largest] + (total - given));
        return off;
    }
}

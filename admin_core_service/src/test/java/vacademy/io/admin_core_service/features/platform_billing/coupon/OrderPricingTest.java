package vacademy.io.admin_core_service.features.platform_billing.coupon;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.platform_billing.coupon.OrderPricing.Kind;
import vacademy.io.admin_core_service.features.platform_billing.coupon.OrderPricing.Line;
import vacademy.io.admin_core_service.features.platform_billing.coupon.OrderPricing.Refusal;
import vacademy.io.admin_core_service.features.platform_billing.coupon.OrderPricing.Result;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OrderPricingTest {

    private static final Instant NOW = Instant.parse("2026-12-04T10:00:00Z");
    // Starter Rs 25,000 + setup Rs 5,000
    private static final List<Line> STARTER = List.of(new Line(Kind.PLAN, "Starter", 2_500_000),
            new Line(Kind.SETUP, "Setup", 500_000));

    private static PlatformCoupon coupon(String type, String value, boolean plans, boolean pages, boolean setup) {
        return new PlatformCoupon("c1", "WELCOME", null, "evalezy", type, new BigDecimal(value), plans, pages, setup,
                null, null, null, true, NOW.minus(1, ChronoUnit.DAYS), NOW.plus(1, ChronoUnit.DAYS), true);
    }

    private static Result price(List<Line> lines, PlatformCoupon c) {
        return OrderPricing.price(lines, c, true, "evalezy", "starter", 0, false, NOW);
    }

    @Test
    void withoutACodeNothingChanges() {
        Result r = OrderPricing.price(STARTER, null, false, "evalezy", "starter", 0, false, NOW);
        assertNull(r.refusal());
        assertEquals(3_000_000, r.baseMinor());
        assertEquals(0, r.discountMinor());
    }

    @Test
    void aPercentCouponOnPlansLeavesTheSetupChargeAlone() {
        Result r = price(STARTER, coupon("PERCENT", "20", true, false, false));
        assertNull(r.refusal());
        assertEquals(500_000, r.discountOn(Kind.PLAN));     // 20% of Rs 25,000
        assertEquals(0, r.discountOn(Kind.SETUP));
        assertEquals(2_500_000, r.baseMinor());
    }

    @Test
    void aWaiveSetupCouponTakesTheWholeSetupCharge() {
        Result r = price(STARTER, coupon("PERCENT", "100", false, false, true));
        assertEquals(500_000, r.discountOn(Kind.SETUP));
        assertEquals(0, r.line(Kind.SETUP).baseMinor());
        assertEquals(2_500_000, r.baseMinor());
    }

    @Test
    void aFlatCouponIsSpreadOverTheLinesItCovers() {
        Result r = price(STARTER, coupon("FLAT", "6000", true, false, true));
        assertEquals(600_000, r.discountMinor());
        // in proportion to what each line can lose (plan down to Re 1, setup to nothing)
        assertEquals(499_997, r.discountOn(Kind.PLAN));
        assertEquals(100_003, r.discountOn(Kind.SETUP));
    }

    @Test
    void aPlanOrPagesLineNeverGoesBelowOneRupee() {
        Result r = price(STARTER, coupon("PERCENT", "100", true, false, true));
        assertEquals(100, r.line(Kind.PLAN).baseMinor());
        assertEquals(0, r.line(Kind.SETUP).baseMinor());
        Result flat = price(List.of(new Line(Kind.PAGES, "Pages", 50_000)), coupon("FLAT", "99999", false, true, false));
        assertEquals(100, flat.line(Kind.PAGES).baseMinor());
    }

    @Test
    void theWindowProductAndKindAreChecked() {
        PlatformCoupon c = coupon("PERCENT", "10", true, false, false);
        assertEquals(Refusal.NOT_STARTED, OrderPricing.price(STARTER, c, true, "evalezy", "starter", 0, false,
                NOW.minus(2, ChronoUnit.DAYS)).refusal());
        assertEquals(Refusal.EXPIRED, OrderPricing.price(STARTER, c, true, "evalezy", "starter", 0, false,
                NOW.plus(1, ChronoUnit.DAYS)).refusal());
        assertEquals(Refusal.WRONG_PRODUCT, OrderPricing.price(STARTER, c, true, "telleo", "starter", 0, false, NOW).refusal());
        // a plans-only coupon on a pages purchase
        assertEquals(Refusal.NOT_FOR_THIS, OrderPricing.price(List.of(new Line(Kind.PAGES, "Pages", 50_000)), c, true,
                "evalezy", null, 0, false, NOW).refusal());
        assertEquals(Refusal.NOT_FOUND, price(STARTER, null).refusal());
        PlatformCoupon off = new PlatformCoupon("c1", "X", null, null, "PERCENT", BigDecimal.TEN, true, false, false,
                null, null, null, true, NOW.minus(1, ChronoUnit.DAYS), NOW.plus(1, ChronoUnit.DAYS), false);
        assertEquals(Refusal.INACTIVE, price(STARTER, off).refusal());
    }

    @Test
    void aRefusedCodeLeavesTheFullPrice() {
        Result r = price(STARTER, null);
        assertEquals(Refusal.NOT_FOUND, r.refusal());
        assertEquals(3_000_000, r.baseMinor());
        assertNull(r.coupon());
    }

    @Test
    void theLimitsAreChecked() {
        PlatformCoupon capped = new PlatformCoupon("c1", "FIRST50", null, "evalezy", "PERCENT", BigDecimal.TEN, true,
                false, false, null, new BigDecimal("50000"), 50, true, NOW.minus(1, ChronoUnit.DAYS),
                NOW.plus(1, ChronoUnit.DAYS), true);
        // Rs 30,000 order against a Rs 50,000 minimum
        assertEquals(Refusal.MIN_ORDER, price(STARTER, capped).refusal());
        List<Line> basic = List.of(new Line(Kind.PLAN, "Basic", 6_000_000), new Line(Kind.SETUP, "Setup", 500_000));
        assertNull(OrderPricing.price(basic, capped, true, "evalezy", "basic", 49, false, NOW).refusal());
        assertEquals(Refusal.USED_UP, OrderPricing.price(basic, capped, true, "evalezy", "basic", 50, false, NOW).refusal());
        assertEquals(Refusal.ALREADY_USED, OrderPricing.price(basic, capped, true, "evalezy", "basic", 3, true, NOW).refusal());
    }

    @Test
    void aCouponForSomePlansWorksOnlyOnThem() {
        PlatformCoupon growthUp = new PlatformCoupon("c1", "GROW", null, "evalezy", "PERCENT", BigDecimal.TEN, true,
                false, true, List.of("growth", "pro", "scale"), null, null, true, NOW.minus(1, ChronoUnit.DAYS),
                NOW.plus(1, ChronoUnit.DAYS), true);
        assertEquals(Refusal.NOT_FOR_THIS, price(STARTER, growthUp).refusal());
        List<Line> growth = List.of(new Line(Kind.PLAN, "Growth", 12_000_000), new Line(Kind.SETUP, "Setup", 500_000));
        Result r = OrderPricing.price(growth, growthUp, true, "evalezy", "growth", 0, false, NOW);
        assertEquals(1_200_000, r.discountOn(Kind.PLAN));
        assertEquals(50_000, r.discountOn(Kind.SETUP));
    }
}

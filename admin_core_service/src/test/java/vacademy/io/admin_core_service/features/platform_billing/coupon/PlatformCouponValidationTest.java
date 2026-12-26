package vacademy.io.admin_core_service.features.platform_billing.coupon;

import org.junit.jupiter.api.Test;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PlatformCouponValidationTest {

    private static final Instant START = Instant.parse("2026-12-05T00:00:00Z");
    private static final Instant END = Instant.parse("2026-12-31T23:59:59Z");

    private static PlatformCouponService.CouponInput input(String code, String type, String value) {
        return new PlatformCouponService.CouponInput(code, null, "evalezy", type, value == null ? null : new BigDecimal(value),
                null, null, null, null, null, null, null, START, END, null);
    }

    @Test
    void aGoodCouponGetsSensibleDefaults() {
        PlatformCoupon c = PlatformCouponService.validate(input(" welcome20 ", "percent", "20"), null);
        assertEquals("WELCOME20", c.code());
        assertEquals("PERCENT", c.discountType());
        assertTrue(c.appliesPlans());
        assertFalse(c.appliesPages());
        assertFalse(c.appliesSetup());
        assertTrue(c.oncePerAccount());
        assertTrue(c.active());
    }

    @Test
    void badCouponsAreRefused() {
        assertThrows(VacademyException.class, () -> PlatformCouponService.validate(input("X", "PERCENT", "10"), null));
        assertThrows(VacademyException.class, () -> PlatformCouponService.validate(input("OK10", "PERCENT", "120"), null));
        assertThrows(VacademyException.class, () -> PlatformCouponService.validate(input("OK10", "HALF", "10"), null));
        assertThrows(VacademyException.class, () -> PlatformCouponService.validate(input("OK10", "FLAT", "0"), null));
        assertThrows(VacademyException.class, () -> PlatformCouponService.validate(
                new PlatformCouponService.CouponInput("OK10", null, null, "FLAT", BigDecimal.TEN, false, false, false,
                        null, null, null, null, START, END, null), null));
        assertThrows(VacademyException.class, () -> PlatformCouponService.validate(
                new PlatformCouponService.CouponInput("OK10", null, null, "FLAT", BigDecimal.TEN, null, null, null,
                        null, null, null, null, END, START, null), null));
        assertThrows(VacademyException.class, () -> PlatformCouponService.validate(
                new PlatformCouponService.CouponInput("OK10", null, null, "FLAT", BigDecimal.TEN, null, null, null,
                        null, null, -1, null, START, END, null), null));
    }

    @Test
    void anUpdateKeepsWhatItDoesNotSend() {
        PlatformCoupon cur = PlatformCouponService.validate(new PlatformCouponService.CouponInput("GROW", "Growth up",
                "evalezy", "PERCENT", BigDecimal.TEN, true, false, true, List.of("Growth", "pro", "growth"),
                new BigDecimal("50000"), 50, true, START, END, true), null);
        assertEquals(List.of("growth", "pro"), cur.planKeys());
        PlatformCoupon off = PlatformCouponService.validate(new PlatformCouponService.CouponInput(null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, false), cur);
        assertEquals("GROW", off.code());
        assertEquals(List.of("growth", "pro"), off.planKeys());
        assertEquals(50, off.maxRedemptions());
        assertFalse(off.active());
    }

    @Test
    void emptyValuesClearOnAnUpdateButNullKeeps() {
        PlatformCoupon cur = PlatformCouponService.validate(new PlatformCouponService.CouponInput("CAP10", "Note", "evalezy",
                "PERCENT", BigDecimal.TEN, true, false, false, List.of("growth"), new BigDecimal("500"), 50, true,
                START, END, true), null);
        PlatformCoupon kept = PlatformCouponService.validate(input(null, null, null), cur);
        assertEquals(50, kept.maxRedemptions());
        assertEquals("Note", kept.description());
        PlatformCoupon cleared = PlatformCouponService.validate(new PlatformCouponService.CouponInput(null, "", "",
                null, null, null, null, null, List.of(), BigDecimal.ZERO, 0, null, null, null, null), cur);
        assertNull(cleared.maxRedemptions());
        assertNull(cleared.description());
        assertNull(cleared.productKey());
        assertNull(cleared.planKeys());
        assertNull(cleared.minOrderInr());
        assertEquals("CAP10", cleared.code());
    }
}

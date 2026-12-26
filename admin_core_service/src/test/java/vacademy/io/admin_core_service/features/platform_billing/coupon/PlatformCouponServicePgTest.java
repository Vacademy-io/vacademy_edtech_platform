package vacademy.io.admin_core_service.features.platform_billing.coupon;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The coupon SQL on a real Postgres with the real V793 migration. Runs only with COUPON_PG_URL
 * (jdbc:postgresql://host:port/db?user=...), e.g. a throwaway local database.
 */
@EnabledIfEnvironmentVariable(named = "COUPON_PG_URL", matches = ".+")
class PlatformCouponServicePgTest {

    static JdbcTemplate jdbc;
    static PlatformCouponService svc;

    @BeforeAll
    static void schema() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource(System.getenv("COUPON_PG_URL"));
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("DROP TABLE IF EXISTS platform_coupon_redemption, platform_coupon CASCADE");
        jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V793__Platform_coupons.sql")));
        svc = new PlatformCouponService(jdbc);
    }

    private static PlatformCouponService.CouponInput input(String code, Integer cap, Boolean once) {
        Instant now = Instant.now();
        return new PlatformCouponService.CouponInput(code, "test", "evalezy", "PERCENT", new BigDecimal("20"), true,
                true, true, List.of("starter"), null, cap, once, now.minus(1, ChronoUnit.HOURS),
                now.plus(1, ChronoUnit.DAYS), true);
    }

    private static List<OrderPricing.Line> starter() {
        return List.of(new OrderPricing.Line(OrderPricing.Kind.PLAN, "Starter", 2_500_000),
                new OrderPricing.Line(OrderPricing.Kind.SETUP, "Setup", 500_000));
    }

    @Test
    void aCouponIsCreatedPricedUsedAndCounted() {
        Map<String, Object> created = svc.create(input("pgtest20", 1, true), "admin-1");
        assertEquals("PGTEST20", created.get("code"));
        assertThrows(Exception.class, () -> svc.create(input("PgTest20", null, true), "admin-1"));

        OrderPricing.Result r = svc.price("inst-a", "evalezy", "starter", starter(), " pgtest20 ");
        assertNull(r.refusal());
        assertEquals(600_000, r.discountMinor());

        // a payment link: pending, not counted yet
        svc.recordPending(r, "inst-a", "pp-1", null);
        assertEquals(0, svc.redeemedCount((String) created.get("id")));
        // paid: counted, and the cap of 1 is now reached for everyone
        svc.markRedeemed("pp-1", null);
        svc.markRedeemed("pp-1", null);
        assertEquals(1, svc.redeemedCount((String) created.get("id")));
        assertTrue(svc.redeemedBy((String) created.get("id"), "inst-a"));
        assertEquals(OrderPricing.Refusal.USED_UP, svc.price("inst-b", "evalezy", "starter", starter(), "PGTEST20").refusal());

        Map<String, Object> listed = svc.get((String) created.get("id"));
        assertEquals(1L, listed.get("redeemed"));
        assertEquals(0, new BigDecimal("6000.00").compareTo((BigDecimal) listed.get("discount_given_inr")));
    }

    @Test
    void aPlanChargeKeepsItsCouponAcrossNewLinks() {
        Map<String, Object> created = svc.create(input("PGPLAN", null, true), "admin-1");
        OrderPricing.Result r = svc.price("inst-c", "evalezy", "starter", starter(), "PGPLAN");
        svc.recordPending(r, "inst-c", "pp-10", "charge-1");
        svc.movePending("charge-1", "pp-11");
        PlatformCouponService.Pending p = svc.pendingForCharge("charge-1").orElseThrow();
        assertEquals("PGPLAN", p.code());
        assertEquals(100_000, p.setupDiscountMinor());
        // paid through the second link, found by its charge
        svc.markRedeemed("pp-11", "charge-1");
        assertEquals(1, svc.redeemedCount((String) created.get("id")));
        assertEquals(OrderPricing.Refusal.ALREADY_USED,
                svc.price("inst-c", "evalezy", "starter", starter(), "PGPLAN").refusal());
        assertTrue(svc.pendingForCharge("charge-1").isEmpty());
    }

    @Test
    void anUpdateStopsACoupon() {
        Map<String, Object> created = svc.create(input("PGSTOP", null, false), "admin-1");
        svc.update((String) created.get("id"), new PlatformCouponService.CouponInput(null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, false), "admin-2");
        assertEquals(OrderPricing.Refusal.INACTIVE, svc.price("inst-d", "evalezy", "starter", starter(), "PGSTOP").refusal());
        assertEquals(OrderPricing.Refusal.NOT_FOUND, svc.price("inst-d", "evalezy", "starter", starter(), "NOPE").refusal());
    }
}

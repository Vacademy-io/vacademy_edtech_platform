package vacademy.io.admin_core_service.features.product_config.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import vacademy.io.admin_core_service.features.product_config.dto.ProductPlanAccessDTO;
import vacademy.io.admin_core_service.features.product_config.dto.ProductPlanDTO;
import vacademy.io.admin_core_service.features.product_config.dto.ProductSettingsDTO;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProductPlanAccessServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-14T10:00:00Z");
    private static final List<ProductPlanDTO> PLANS = List.of(
            ProductPlanDTO.builder().key("starter").name("Starter").priceInr(5000).credits(100).users(1).build(),
            ProductPlanDTO.builder().key("team").name("Team").priceInr(20000).credits(2000).users(15).build());

    private static ProductPlanAccessService.InstituteRow trial(Instant ends) {
        return new ProductPlanAccessService.InstituteRow("evalezy", "FREE_TRIAL", Timestamp.from(ends));
    }

    @Test
    void aTrialIsForOneTeacher() {
        ProductPlanAccessDTO a = ProductPlanAccessService.decide("evalezy", trial(NOW.plus(2, ChronoUnit.DAYS)),
                null, PLANS, 12, null, NOW);
        assertEquals(ProductPlanAccessDTO.STATUS_TRIAL, a.getStatus());
        assertEquals(1, a.getSeatLimit());
        assertFalse(a.isTrialExpired());
        assertEquals(2, a.getPlans().size());
    }

    @Test
    void aLapsedTrialSaysSo() {
        ProductPlanAccessDTO a = ProductPlanAccessService.decide("evalezy", trial(NOW.minus(1, ChronoUnit.HOURS)),
                null, PLANS, 12, null, NOW);
        assertTrue(a.isTrialExpired());
    }

    @Test
    void theTeamPlanGivesItsUsers() {
        ProductPlanAccessDTO a = ProductPlanAccessService.decide("evalezy", trial(NOW.minus(5, ChronoUnit.DAYS)),
                new ProductPlanAccessService.LivePlan("evalezy_team", Timestamp.from(NOW.plus(365, ChronoUnit.DAYS))),
                PLANS, 12, null, NOW);
        assertEquals(ProductPlanAccessDTO.STATUS_PLAN, a.getStatus());
        assertEquals("team", a.getPlanKey());
        assertEquals(15, a.getSeatLimit());
        assertEquals(2000, a.getPlanCredits());
        assertNotNull(a.getPlanEndsAt());
    }

    @Test
    void aPlanWithNoUserCountIsNotLimited() {
        List<ProductPlanDTO> pagePlans = List.of(
                ProductPlanDTO.builder().key("starter").name("Starter").priceInr(25000).credits(35000).build());
        ProductPlanAccessDTO a = ProductPlanAccessService.decide("evalezy", trial(NOW),
                new ProductPlanAccessService.LivePlan("evalezy_starter", null), pagePlans, 12, null, NOW);
        assertEquals(ProductPlanAccessDTO.STATUS_PLAN, a.getStatus());
        assertNull(a.getSeatLimit());
        assertEquals(35000, a.getPlanCredits());
    }

    @Test
    void theStarterPlanIsOneUser() {
        ProductPlanAccessDTO a = ProductPlanAccessService.decide("evalezy", trial(NOW),
                new ProductPlanAccessService.LivePlan("evalezy_starter", null), PLANS, 12, null, NOW);
        assertEquals("starter", a.getPlanKey());
        assertEquals(1, a.getSeatLimit());
    }

    @Test
    void aWorkspaceWeSetUpByHandIsNotLimited() {
        ProductPlanAccessDTO a = ProductPlanAccessService.decide("evalezy",
                new ProductPlanAccessService.InstituteRow("evalezy", "PROD", null),
                new ProductPlanAccessService.LivePlan("ai_pro", null), PLANS, 12, null, NOW);
        assertEquals(ProductPlanAccessDTO.STATUS_MANAGED, a.getStatus());
        assertNull(a.getSeatLimit());
    }

    @Test
    void aBuyAccountWaitsForPaymentUntilItsPlanIsLive() {
        ProductPlanAccessService.InstituteRow buying = new ProductPlanAccessService.InstituteRow("evalezy", "LEAD", null);
        ProductPlanAccessDTO pending = ProductPlanAccessService.decide("evalezy", buying, null, PLANS, 12, null, NOW);
        assertEquals(ProductPlanAccessDTO.STATUS_PAYMENT_PENDING, pending.getStatus());
        assertEquals(1, pending.getSeatLimit());
        ProductPlanAccessDTO paid = ProductPlanAccessService.decide("evalezy", buying,
                new ProductPlanAccessService.LivePlan("evalezy_starter", null), PLANS, 12, null, NOW);
        assertEquals(ProductPlanAccessDTO.STATUS_PLAN, paid.getStatus());
    }

    /** access() for an Evalezy workspace with no live plan; its trial (when tagged one) ended long ago. */
    private static ProductPlanAccessDTO accessOf(String leadTag, Boolean boughtPages) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PlatformProductService products = mock(PlatformProductService.class);
        when(products.find("evalezy")).thenReturn(Optional.of(new ProductSettingsDTO()));
        Timestamp ended = "FREE_TRIAL".equals(leadTag) ? Timestamp.from(NOW.minus(300, ChronoUnit.DAYS)) : null;
        when(jdbc.query(contains("FROM institutes"), any(RowMapper.class), eq("inst")))
                .thenReturn(List.of(new ProductPlanAccessService.InstituteRow("evalezy", leadTag, ended)));
        when(jdbc.query(contains("institute_ai_subscription"), any(RowMapper.class), eq("inst"))).thenReturn(List.of());
        var bought = when(jdbc.queryForObject(contains("PRODUCT_PAGES"), eq(Boolean.class), eq("inst")));
        if (boughtPages == null) {
            bought.thenThrow(new RuntimeException("db down"));
        } else {
            bought.thenReturn(boughtPages);
        }
        return new ProductPlanAccessService(jdbc, products).access("inst");
    }

    @Test
    void aWorkspaceThatBoughtPagesIsPayAsYouGoNotALapsedTrial() {
        ProductPlanAccessDTO a = accessOf("FREE_TRIAL", true);
        assertTrue(a.isPayAsYouGo());
        assertFalse(a.isTrialExpired());
        assertNull(a.getTrialEndsAt());
        assertEquals(1, a.getSeatLimit());
    }

    @Test
    void aBuyAccountThatBoughtPagesInsteadIsNotHeldForPayment() {
        ProductPlanAccessDTO a = accessOf("LEAD", true);
        assertTrue(a.isPayAsYouGo());
        assertEquals(ProductPlanAccessDTO.STATUS_TRIAL, a.getStatus());
        assertEquals(1, a.getSeatLimit());
    }

    @Test
    void withoutBoughtPagesNothingChanges() {
        for (Boolean bought : new Boolean[] {false, null}) {
            ProductPlanAccessDTO trial = accessOf("FREE_TRIAL", bought);
            assertFalse(trial.isPayAsYouGo());
            assertTrue(trial.isTrialExpired());
            assertNotNull(trial.getTrialEndsAt());
            assertEquals(ProductPlanAccessDTO.STATUS_PAYMENT_PENDING, accessOf("LEAD", bought).getStatus());
        }
        // Set up by us: still "managed", with no user limit, even after it buys pages.
        ProductPlanAccessDTO managed = accessOf("PROD", true);
        assertEquals(ProductPlanAccessDTO.STATUS_MANAGED, managed.getStatus());
        assertFalse(managed.isPayAsYouGo());
        assertNull(managed.getSeatLimit());
    }
}

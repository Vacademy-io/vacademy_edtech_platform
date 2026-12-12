package vacademy.io.admin_core_service.features.credits.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.credits.dto.PagesOfferDTO;
import vacademy.io.admin_core_service.features.product_config.dto.ProductPlanAccessDTO;

import java.math.BigDecimal;

import org.mockito.ArgumentCaptor;
import vacademy.io.admin_core_service.features.credits.dto.CreditPackPurchaseResponseDTO;
import vacademy.io.admin_core_service.features.platform_billing.coupon.OrderPricing;
import vacademy.io.admin_core_service.features.platform_billing.coupon.PlatformCoupon;
import vacademy.io.admin_core_service.features.platform_billing.coupon.PlatformCouponService;
import vacademy.io.admin_core_service.features.platform_billing.coupon.ProductSetupFeeService;
import java.util.List;
import vacademy.io.admin_core_service.features.platform_billing.enums.PlatformPaymentItemKind;
import vacademy.io.admin_core_service.features.product_config.service.ProductPlanAccessService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProductPagesTopUpServiceTest {

    private static ProductPlanAccessDTO.ProductPlanAccessDTOBuilder evalezy(String status) {
        return ProductPlanAccessDTO.builder().product("evalezy").status(status)
                .extraCreditPriceInr(BigDecimal.ONE);
    }

    @Test
    void withoutAPlanAPageIsThePayAsYouGoPrice() {
        ProductPagesTopUpService.Price p = ProductPagesTopUpService.price(
                evalezy(ProductPlanAccessDTO.STATUS_TRIAL).build());
        assertEquals(PagesOfferDTO.BASIS_PAY_AS_YOU_GO, p.basis());
        assertEquals(new BigDecimal("1.0000"), p.perPage());
        // 500 pages at Rs 1 = Rs 500 before GST
        assertEquals(50_000L, ProductPagesTopUpService.baseAmountMinor(500, p.perPage()));
    }

    @Test
    void aPlanHolderPaysThePlansPerPagePricePlusFifteenPercent() {
        // Starter: Rs 25,000 for 35,000 pages = Rs 0.7143 a page; + 15% = Rs 0.8214
        ProductPagesTopUpService.Price p = ProductPagesTopUpService.price(
                evalezy(ProductPlanAccessDTO.STATUS_PLAN).planKey("starter").planPriceInr(25000).planCredits(35000).build());
        assertEquals(PagesOfferDTO.BASIS_PLAN_TOP_UP, p.basis());
        assertEquals(new BigDecimal("0.8214"), p.perPage());
        // 10,000 pages = Rs 8,214.00
        assertEquals(821_400L, ProductPagesTopUpService.baseAmountMinor(10_000, p.perPage()));
        // Scale: Rs 5,00,000 for 11,00,000 pages = Rs 0.4545; + 15% = Rs 0.5227
        assertEquals(new BigDecimal("0.5227"), ProductPagesTopUpService.price(
                evalezy(ProductPlanAccessDTO.STATUS_PLAN).planPriceInr(500000).planCredits(1100000).build()).perPage());
    }

    @Test
    void aPlanTopUpNeverCostsMoreThanPayAsYouGo() {
        // A small plan whose per-page price is above the pay-as-you-go price (Rs 5,000 for 100 pages).
        ProductPagesTopUpService.Price p = ProductPagesTopUpService.price(
                evalezy(ProductPlanAccessDTO.STATUS_PLAN).planPriceInr(5000).planCredits(100).build());
        assertEquals(new BigDecimal("1.0000"), p.perPage());
    }

    @Test
    void aPlanWithoutPagesFallsBackToPayAsYouGo() {
        ProductPagesTopUpService.Price p = ProductPagesTopUpService.price(
                evalezy(ProductPlanAccessDTO.STATUS_PLAN).planPriceInr(32000).planCredits(0).build());
        assertEquals(PagesOfferDTO.BASIS_PAY_AS_YOU_GO, p.basis());
    }

    @Test
    void theAmountIsRoundedToThePaisa() {
        // 501 pages at Rs 0.8214 = Rs 411.5214 -> 41,152 paise
        assertEquals(41_152L, ProductPagesTopUpService.baseAmountMinor(501, new BigDecimal("0.8214")));
        assertEquals("EVALEZY_PAGES", ProductPagesTopUpService.code("evalezy"));
    }

    @Test
    void aPagePurchaseIsAProductPagesLineWithoutAPack() {
        // A pack-less CREDIT_PACK line is refused by the database (ck_ppi_pack_required).
        ProductPlanAccessService access = mock(ProductPlanAccessService.class);
        CreditPackService packs = mock(CreditPackService.class);
        when(access.access("inst")).thenReturn(evalezy(ProductPlanAccessDTO.STATUS_TRIAL).build());
        PlatformCouponService coupons = mock(PlatformCouponService.class);
        ProductSetupFeeService setup = mock(ProductSetupFeeService.class);
        when(coupons.price(any(), any(), any(), any(), any())).thenAnswer(inv -> OrderPricing.price(
                inv.getArgument(3), null, false, "evalezy", null, 0, false, java.time.Instant.now()));
        when(packs.createCustomOrder(any(), any(), any(), any(), any(), anyList()))
                .thenReturn(CreditPackPurchaseResponseDTO.builder().platformPaymentId("pp-1").build());
        new ProductPagesTopUpService(access, packs, coupons, setup).purchase("inst", 500, null, null, null, "27");
        List<CreditPackService.PricedLine> lines = captureLines(packs);
        assertEquals(1, lines.size());
        assertEquals(50_000L, lines.get(0).baseAmountMinor());
        assertEquals(PlatformPaymentItemKind.PRODUCT_PAGES, lines.get(0).line().kindOrDefault());
        assertNull(lines.get(0).line().packId());
        assertEquals(new BigDecimal(500), lines.get(0).line().credits());
    }

    @SuppressWarnings("unchecked")
    private static List<CreditPackService.PricedLine> captureLines(CreditPackService packs) {
        ArgumentCaptor<List<CreditPackService.PricedLine>> c = ArgumentCaptor.forClass(List.class);
        verify(packs).createCustomOrder(eq("inst"), any(), any(), any(), any(), c.capture());
        return c.getValue();
    }

    private static PlatformCoupon couponFor(boolean pages, boolean setup) {
        java.time.Instant now = java.time.Instant.now();
        return new PlatformCoupon("c1", "WELCOME", null, null, "PERCENT", new BigDecimal("100"), false, pages, setup,
                null, null, null, true, now.minusSeconds(3600), now.plusSeconds(3600), true);
    }

    @Test
    void aFirstPaymentCarriesTheSetupChargeAsItsOwnLine() {
        ProductPlanAccessService access = mock(ProductPlanAccessService.class);
        CreditPackService packs = mock(CreditPackService.class);
        PlatformCouponService coupons = mock(PlatformCouponService.class);
        ProductSetupFeeService setup = mock(ProductSetupFeeService.class);
        when(access.access("inst")).thenReturn(evalezy(ProductPlanAccessDTO.STATUS_TRIAL).build());
        when(setup.dueMinor("inst")).thenReturn(500_000L);
        // a coupon that waives the setup charge
        when(coupons.price(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            boolean code = "WELCOME".equalsIgnoreCase(inv.getArgument(4));
            return OrderPricing.price(inv.getArgument(3), code ? couponFor(false, true) : null, code, "evalezy", null,
                    0, false, java.time.Instant.now());
        });
        when(packs.createCustomOrder(any(), any(), any(), any(), any(), anyList()))
                .thenReturn(CreditPackPurchaseResponseDTO.builder().platformPaymentId("pp-1").build());
        ProductPagesTopUpService svc = new ProductPagesTopUpService(access, packs, coupons, setup);

        svc.purchase("inst", 500, null, null, null, null, "27");
        List<CreditPackService.PricedLine> lines = captureLines(packs);
        assertEquals(2, lines.size());
        assertEquals(PlatformPaymentItemKind.SETUP_FEE, lines.get(1).line().kindOrDefault());
        assertEquals(500_000L, lines.get(1).baseAmountMinor());
        assertEquals(BigDecimal.ZERO, lines.get(1).line().credits());

        // with the waiver the setup line is left off and the use is recorded on the payment
        org.mockito.Mockito.clearInvocations(packs);
        svc.purchase("inst", 500, "welcome", null, null, null, "27");
        assertEquals(1, captureLines(packs).size());
        verify(coupons).recordPending(org.mockito.ArgumentMatchers.argThat(r -> r != null && r.coupon() != null), eq("inst"), eq("pp-1"), eq(null));
    }

    @Test
    void aCodeThatDoesNotApplyStopsThePurchase() {
        ProductPlanAccessService access = mock(ProductPlanAccessService.class);
        CreditPackService packs = mock(CreditPackService.class);
        PlatformCouponService coupons = mock(PlatformCouponService.class);
        when(access.access("inst")).thenReturn(evalezy(ProductPlanAccessDTO.STATUS_TRIAL).build());
        when(coupons.price(any(), any(), any(), any(), any())).thenAnswer(inv -> OrderPricing.price(
                inv.getArgument(3), null, true, "evalezy", null, 0, false, java.time.Instant.now()));
        ProductPagesTopUpService svc = new ProductPagesTopUpService(access, packs, coupons,
                mock(ProductSetupFeeService.class));
        org.junit.jupiter.api.Assertions.assertThrows(vacademy.io.common.exceptions.VacademyException.class,
                () -> svc.purchase("inst", 500, "NOPE", null, null, null, "27"));
        org.mockito.Mockito.verifyNoInteractions(packs);
    }
}

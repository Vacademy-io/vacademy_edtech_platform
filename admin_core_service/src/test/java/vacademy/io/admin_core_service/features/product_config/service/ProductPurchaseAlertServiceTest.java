package vacademy.io.admin_core_service.features.product_config.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import vacademy.io.admin_core_service.features.ai_plans_billing.client.AiPlansInternalClient;
import vacademy.io.admin_core_service.features.platform_billing.entity.PlatformInvoice;
import vacademy.io.admin_core_service.features.platform_billing.entity.PlatformPayment;
import vacademy.io.admin_core_service.features.platform_billing.entity.PlatformPaymentItem;
import vacademy.io.admin_core_service.features.platform_billing.enums.PlatformPaymentItemKind;
import vacademy.io.admin_core_service.features.platform_billing.repository.PlatformPaymentItemRepository;
import vacademy.io.admin_core_service.features.platform_billing.repository.PlatformPaymentRepository;
import vacademy.io.admin_core_service.features.product_config.dto.ProductSettingsDTO;
import vacademy.io.admin_core_service.features.product_config.dto.PurchaseEventDTO;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProductPurchaseAlertServiceTest {

    @Mock JdbcTemplate jdbc;
    @Mock PlatformProductService products;
    @Mock ProductAlertService alerts;
    @Mock AiPlansInternalClient client;
    @Mock PlatformPaymentRepository payments;
    @Mock PlatformPaymentItemRepository items;

    ProductPurchaseAlertService service;
    PlatformPayment payment;
    List<PlatformPaymentItem> planItems;
    PlatformInvoice invoice;

    @BeforeEach
    void setUp() {
        service = new ProductPurchaseAlertService(jdbc, products, alerts, client, payments, items);
        payment = new PlatformPayment();
        payment.setId("pay-2");
        payment.setInstituteId("inst-1");
        payment.setCurrency("INR");
        payment.setTotalAmountMinor(2_950_000L);
        payment.setPaidAt(Instant.parse("2026-12-14T20:00:00Z")); // already the 15th in India
        payment.setCreatedAt(LocalDateTime.of(2026, 12, 14, 19, 0));
        PlatformPaymentItem plan = new PlatformPaymentItem();
        plan.setItemKind(PlatformPaymentItemKind.AI_SUBSCRIPTION);
        plan.setSubscriptionChargeId("chg-2");
        plan.setDescriptionSnapshot("Starter plan, 12 months");
        planItems = List.of(plan);
        invoice = new PlatformInvoice();
        invoice.setInvoiceNumber("VT/2627/I00012");
        lenient().when(jdbc.query(anyString(), any(RowMapper.class), eq("inst-1")))
                .thenReturn(List.of(new ProductPurchaseAlertService.Institute("evalezy", "Sunrise School",
                        "owner@sunrise.in", "919876543210", "Pune", "Maharashtra")));
        lenient().when(products.find("evalezy")).thenReturn(Optional.of(ProductSettingsDTO.builder().build()));
        lenient().when(client.charge("chg-2", "inst-1")).thenReturn(Map.of("id", "chg-2", "kind", "PERIOD",
                "plan_name", "Starter"));
    }

    private PurchaseEventDTO sent() {
        ArgumentCaptor<PurchaseEventDTO> event = ArgumentCaptor.forClass(PurchaseEventDTO.class);
        verify(alerts).purchaseCompleted(eq("evalezy"), event.capture());
        return event.getValue();
    }

    @Test
    void tellsTheTeamWhoPaidForWhatAndHowMuch() {
        service.paid(payment, planItems, invoice);
        PurchaseEventDTO e = sent();
        assertEquals("Sunrise School", e.getInstituteName());
        assertEquals("owner@sunrise.in", e.getEmail());
        assertEquals("919876543210", e.getPhone());
        assertEquals("Pune, Maharashtra", e.getLocation());
        assertEquals("Starter", e.getPlan());
        assertEquals("₹29,500", e.getAmount());
        assertEquals("15 Dec 2026", e.getPaidOn());
        assertEquals("VT/2627/I00012", e.getInvoiceNumber());
        assertEquals("New purchase", e.getKind());
    }

    @Test
    void aSecondPlanPaymentIsARenewal() {
        PlatformPayment first = new PlatformPayment();
        first.setId("pay-1");
        first.setCreatedAt(LocalDateTime.of(2025, 12, 14, 19, 0));
        when(payments.findByInstituteIdAndPaymentStatusInOrderByCreatedAtDesc(eq("inst-1"), anyCollection()))
                .thenReturn(List.of(payment, first));
        when(items.findByPlatformPaymentId("pay-1")).thenReturn(planItems);
        service.paid(payment, planItems, invoice);
        assertEquals("Renewal", sent().getKind());
    }

    @Test
    void anEarlierCreditPackIsNotAPlan() {
        PlatformPayment pack = new PlatformPayment();
        pack.setId("pay-0");
        pack.setCreatedAt(LocalDateTime.of(2026, 1, 1, 0, 0));
        PlatformPaymentItem packItem = new PlatformPaymentItem();
        packItem.setItemKind(PlatformPaymentItemKind.CREDIT_PACK);
        when(payments.findByInstituteIdAndPaymentStatusInOrderByCreatedAtDesc(eq("inst-1"), anyCollection()))
                .thenReturn(List.of(pack));
        when(items.findByPlatformPaymentId("pay-0")).thenReturn(List.of(packItem));
        service.paid(payment, planItems, invoice);
        assertEquals("New purchase", sent().getKind());
    }

    @Test
    void anUpgradeChargeSaysUpgrade() {
        when(client.charge("chg-2", "inst-1")).thenReturn(Map.of("id", "chg-2", "kind", "UPGRADE", "plan_name", "Growth"));
        service.paid(payment, planItems, invoice);
        PurchaseEventDTO e = sent();
        assertEquals("Upgrade", e.getKind());
        assertEquals("Growth", e.getPlan());
    }

    @Test
    void theInvoiceLineNamesThePlanWhenTheChargeCannotBeRead() {
        when(client.charge("chg-2", "inst-1")).thenThrow(new RuntimeException("ai_service down"));
        service.paid(payment, planItems, invoice);
        assertEquals("Starter plan, 12 months", sent().getPlan());
    }

    @Test
    void aProductWithoutSettingsGetsNoAlert() {
        when(products.find("evalezy")).thenReturn(Optional.empty());
        service.paid(payment, planItems, invoice);
        verify(alerts, never()).purchaseCompleted(anyString(), any());
    }

    @Test
    void anInstituteWithNoProductCountsAsTheMainProduct() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq("inst-1")))
                .thenReturn(List.of(new ProductPurchaseAlertService.Institute(null, "Sunrise School", null, null, null, null)));
        when(products.find("vacademy")).thenReturn(Optional.of(ProductSettingsDTO.builder().build()));
        service.paid(payment, planItems, invoice);
        verify(alerts).purchaseCompleted(eq("vacademy"), any());
    }

    @Test
    void neverThrowsIntoThePayment() {
        when(products.find("evalezy")).thenThrow(new IllegalStateException("db down"));
        service.paid(payment, planItems, invoice);
        verify(alerts, never()).purchaseCompleted(anyString(), any());
    }
}

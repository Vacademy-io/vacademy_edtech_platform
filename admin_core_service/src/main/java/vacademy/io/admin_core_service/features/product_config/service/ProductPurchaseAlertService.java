package vacademy.io.admin_core_service.features.product_config.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.ai_plans_billing.client.AiPlansInternalClient;
import vacademy.io.admin_core_service.features.ai_plans_billing.client.ChargeView;
import vacademy.io.admin_core_service.features.ai_plans_billing.notify.AiPlansBillingMailer;
import vacademy.io.admin_core_service.features.platform_billing.entity.PlatformInvoice;
import vacademy.io.admin_core_service.features.platform_billing.entity.PlatformPayment;
import vacademy.io.admin_core_service.features.platform_billing.entity.PlatformPaymentItem;
import vacademy.io.admin_core_service.features.platform_billing.enums.PlatformPaymentItemKind;
import vacademy.io.admin_core_service.features.platform_billing.enums.PlatformPaymentResult;
import vacademy.io.admin_core_service.features.platform_billing.repository.PlatformPaymentItemRepository;
import vacademy.io.admin_core_service.features.platform_billing.repository.PlatformPaymentRepository;
import vacademy.io.admin_core_service.features.product_config.dto.PurchaseEventDTO;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Collects what the team wants to know about a paid plan (who, which plan, how much) from the
 * payment and the institute, and hands it to {@link ProductAlertService}. Never throws: a plan
 * payment must not fail because an alert could not be put together.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductPurchaseAlertService {

    static final String DEFAULT_PRODUCT = "vacademy";
    static final String NEW_PURCHASE = "New purchase";
    static final String RENEWAL = "Renewal";
    static final String UPGRADE = "Upgrade";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
            .withZone(ZoneId.of("Asia/Kolkata"));
    private static final Set<PlatformPaymentResult> KEPT = Set.of(PlatformPaymentResult.PAID,
            PlatformPaymentResult.PARTIALLY_REFUNDED, PlatformPaymentResult.REFUNDED);

    private final JdbcTemplate jdbc;
    private final PlatformProductService products;
    private final ProductAlertService alerts;
    private final AiPlansInternalClient client;
    private final PlatformPaymentRepository paymentRepository;
    private final PlatformPaymentItemRepository itemRepository;

    /** Call once per paid plan payment (the caller claims it). */
    public void paid(PlatformPayment payment, List<PlatformPaymentItem> items, PlatformInvoice invoice) {
        try {
            Institute institute = institute(payment.getInstituteId());
            String productKey = StringUtils.hasText(institute.product()) ? institute.product().trim() : DEFAULT_PRODUCT;
            if (products.find(productKey).isEmpty()) {
                return;
            }
            alerts.purchaseCompleted(productKey, event(payment, items, invoice, institute));
        } catch (Exception e) {
            log.warn("[purchase-alert] payment {} not reported: {}", payment.getId(), e.getMessage());
        }
    }

    PurchaseEventDTO event(PlatformPayment payment, List<PlatformPaymentItem> items, PlatformInvoice invoice,
            Institute institute) {
        String chargeId = chargeIdOf(items);
        ChargeView charge = charge(chargeId, payment.getInstituteId());
        return PurchaseEventDTO.builder()
                .instituteId(payment.getInstituteId())
                .instituteName(firstText(institute.name(), payment.getBuyerLegalName()))
                .email(institute.email())
                .phone(institute.phone())
                .location(Stream.of(institute.city(), institute.state()).filter(StringUtils::hasText)
                        .map(String::trim).collect(java.util.stream.Collectors.joining(", ")))
                .kind(kind(payment, charge))
                .plan(planOf(charge, items))
                .amount(AiPlansBillingMailer.money(payment.getTotalAmountMinor(), payment.getCurrency()))
                .paidOn(DAY.format(payment.getPaidAt() != null ? payment.getPaidAt() : Instant.now()))
                .invoiceNumber(invoice == null ? null : invoice.getInvoiceNumber())
                .build();
    }

    /** An upgrade charge, else a renewal when the institute paid for a plan before, else the first purchase. */
    private String kind(PlatformPayment payment, ChargeView charge) {
        if (charge != null && charge.isUpgrade()) {
            return UPGRADE;
        }
        return paidPlanBefore(payment) ? RENEWAL : NEW_PURCHASE;
    }

    private boolean paidPlanBefore(PlatformPayment payment) {
        try {
            return paymentRepository.findByInstituteIdAndPaymentStatusInOrderByCreatedAtDesc(
                            payment.getInstituteId(), KEPT).stream()
                    .filter(p -> !p.getId().equals(payment.getId()))
                    .filter(p -> payment.getCreatedAt() == null || p.getCreatedAt() == null
                            || p.getCreatedAt().isBefore(payment.getCreatedAt()))
                    .anyMatch(p -> chargeIdOf(itemRepository.findByPlatformPaymentId(p.getId())) != null);
        } catch (Exception e) {
            return false;
        }
    }

    private ChargeView charge(String chargeId, String instituteId) {
        if (chargeId == null) {
            return null;
        }
        try {
            Map<String, Object> raw = client.charge(chargeId, instituteId);
            return ChargeView.from(raw);
        } catch (Exception e) {
            return null;
        }
    }

    static String planOf(ChargeView charge, List<PlatformPaymentItem> items) {
        if (charge != null && StringUtils.hasText(charge.planName())) {
            return charge.planName();
        }
        if (items != null) {
            for (PlatformPaymentItem i : items) {
                if (i.getItemKind() == PlatformPaymentItemKind.AI_SUBSCRIPTION
                        && StringUtils.hasText(i.getDescriptionSnapshot())) {
                    return i.getDescriptionSnapshot();
                }
            }
        }
        return null;
    }

    private static String chargeIdOf(List<PlatformPaymentItem> items) {
        if (items == null) {
            return null;
        }
        return items.stream()
                .filter(i -> i.getItemKind() == PlatformPaymentItemKind.AI_SUBSCRIPTION
                        && StringUtils.hasText(i.getSubscriptionChargeId()))
                .map(PlatformPaymentItem::getSubscriptionChargeId).findFirst().orElse(null);
    }

    private Institute institute(String instituteId) {
        return jdbc.query("SELECT product, name, email, mobile_number, city, state FROM institutes WHERE id = ?",
                (rs, n) -> new Institute(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6)), instituteId)
                .stream().findFirst().orElse(new Institute(null, null, null, null, null, null));
    }

    private static String firstText(String a, String b) {
        return StringUtils.hasText(a) ? a : b;
    }

    record Institute(String product, String name, String email, String phone, String city, String state) {
    }
}

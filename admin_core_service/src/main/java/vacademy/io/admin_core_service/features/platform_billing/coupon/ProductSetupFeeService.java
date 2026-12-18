package vacademy.io.admin_core_service.features.platform_billing.coupon;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.product_config.dto.ProductSettingsDTO;
import vacademy.io.admin_core_service.features.product_config.service.PlatformProductService;

import java.util.Locale;

/**
 * A product workspace's one-time setup and support charge (product settings, setup_fee_inr):
 * added to its first payment of any kind (a plan, or pay-as-you-go pages) and never again.
 * "First" = the workspace has no paid platform payment yet and we have not marked it paid by hand
 * (a customer who paid us outside the app has no platform payment, but did pay for the setup).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductSetupFeeService {

    /** What we tag a workspace once it has paid us; sign-ups start as FREE_TRIAL or LEAD. */
    private static final String LEAD_TAG_PAID = "PROD";

    private final JdbcTemplate jdbc;
    private final PlatformProductService products;

    /** Paise before GST due on this workspace's next payment; 0 when none. Never throws. */
    public long dueMinor(String instituteId) {
        try {
            String product = productOf(instituteId);
            if (product == null) return 0;
            Integer fee = products.find(product).map(ProductSettingsDTO::getSetupFeeInr).orElse(null);
            if (fee == null || fee <= 0 || markedPaid(instituteId) || hasPaid(instituteId)) return 0;
            return fee * 100L;
        } catch (Exception e) {
            log.warn("[setup-fee] could not work out the setup charge for {}: {}", instituteId, e.getMessage());
            return 0;
        }
    }

    /** The product's setup charge in rupees whatever the workspace paid before (for display); null = none. */
    public Integer feeInr(String productKey) {
        if (!StringUtils.hasText(productKey)) return null;
        Integer fee = products.find(productKey.toLowerCase(Locale.ROOT)).map(ProductSettingsDTO::getSetupFeeInr).orElse(null);
        return fee == null || fee <= 0 ? null : fee;
    }

    public boolean hasPaid(String instituteId) {
        Boolean paid = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM platform_payment WHERE institute_id = ? "
                + "AND payment_status IN ('PAID', 'PARTIALLY_REFUNDED', 'REFUNDED'))", Boolean.class, instituteId);
        return Boolean.TRUE.equals(paid);
    }

    /** Paid outside the app (bank transfer, cash) and tagged paid by us. */
    boolean markedPaid(String instituteId) {
        return jdbc.query("SELECT lead_tag FROM institutes WHERE id = ?", (rs, n) -> rs.getString(1), instituteId)
                .stream().anyMatch(LEAD_TAG_PAID::equalsIgnoreCase);
    }

    String productOf(String instituteId) {
        return jdbc.query("SELECT product FROM institutes WHERE id = ?", (rs, n) -> rs.getString(1), instituteId)
                .stream().filter(StringUtils::hasText).map(p -> p.toLowerCase(Locale.ROOT))
                .filter(p -> !"vacademy".equals(p)).findFirst().orElse(null);
    }

    public static final String LABEL = "One-time setup and support (training, app setup, a week of dedicated support)";
}

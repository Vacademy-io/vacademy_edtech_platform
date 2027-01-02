package vacademy.io.admin_core_service.features.platform_billing.coupon;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** One row of platform_coupon (V793). Rupee amounts are before GST. */
public record PlatformCoupon(
        String id,
        String code,
        String description,
        String productKey,
        String discountType,
        BigDecimal discountValue,
        boolean appliesPlans,
        boolean appliesPages,
        boolean appliesSetup,
        List<String> planKeys,
        BigDecimal minOrderInr,
        Integer maxRedemptions,
        boolean oncePerAccount,
        Instant startsAt,
        Instant endsAt,
        boolean active) {

    public static final String PERCENT = "PERCENT";
    public static final String FLAT = "FLAT";

    public boolean isPercent() {
        return PERCENT.equals(discountType);
    }
}

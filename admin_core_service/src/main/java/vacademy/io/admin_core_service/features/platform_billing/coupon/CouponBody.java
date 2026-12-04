package vacademy.io.admin_core_service.features.platform_billing.coupon;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** A coupon as the health dashboard sends it (snake_case; times as ISO instants, e.g. 2026-12-05T00:00:00Z). */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class CouponBody {
    private String code;
    private String description;
    private String productKey;
    /** PERCENT or FLAT. */
    private String discountType;
    /** Percent (1-100) or rupees before GST. */
    private BigDecimal discountValue;
    private Boolean appliesPlans;
    private Boolean appliesPages;
    private Boolean appliesSetup;
    /** Website plan keys (starter, growth); empty = every plan. */
    private List<String> planKeys;
    private BigDecimal minOrderInr;
    private Integer maxRedemptions;
    private Boolean oncePerAccount;
    private Instant startsAt;
    private Instant endsAt;
    private Boolean active;

    PlatformCouponService.CouponInput toInput() {
        return new PlatformCouponService.CouponInput(code, description, productKey, discountType, discountValue,
                appliesPlans, appliesPages, appliesSetup, planKeys, minOrderInr, maxRedemptions, oncePerAccount,
                startsAt, endsAt, active);
    }
}

package vacademy.io.admin_core_service.features.ai_plans_billing.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.ai_plans_billing.AiPlansBillingException;
import vacademy.io.admin_core_service.features.platform_billing.coupon.OrderPricing;
import vacademy.io.admin_core_service.features.platform_billing.coupon.PlatformCouponService;
import vacademy.io.admin_core_service.features.platform_billing.coupon.ProductSetupFeeService;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What a plan purchase costs before GST: the plan (as listed) and, on a workspace's first
 * payment, the one-time setup charge, with a coupon on top. The plan part of the discount goes
 * to the plans service on the first charge; the setup part rides on the payment as its own line.
 */
@Service
@RequiredArgsConstructor
public class PlanCheckoutPricing {

    private final JdbcTemplate jdbc;
    private final PlatformCouponService coupons;
    private final ProductSetupFeeService setupFees;

    static final BigDecimal GST = new BigDecimal("0.18");

    public record Checkout(OrderPricing.Result priced, String planName, String planKey, String productKey) {
        public long planDiscountMinor() {
            return priced.discountOn(OrderPricing.Kind.PLAN);
        }

        public String couponCode() {
            return priced.coupon() == null ? null : priced.coupon().code();
        }

        /** The setup line to add to the payment (after the coupon), or null when none is due or it is waived. */
        public AiSubscriptionPaymentService.SetupLine setupLine() {
            OrderPricing.PricedLine s = priced.line(OrderPricing.Kind.SETUP);
            if (s == null || s.baseMinor() <= 0) return null;
            return new AiSubscriptionPaymentService.SetupLine(s.baseMinor(), s.listMinor(), s.discountMinor(),
                    couponCode());
        }
    }

    public Checkout forPlan(String instituteId, String planVersionId, String couponCode) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT v.price_minor, v.is_tax_inclusive, p.plan_key, "
                + "p.name FROM ai_plan_version v JOIN ai_plan p ON p.id = v.plan_id WHERE v.id = CAST(? AS UUID)",
                planVersionId);
        if (rows.isEmpty()) {
            throw new AiPlansBillingException(org.springframework.http.HttpStatus.NOT_FOUND,
                    AiPlansBillingException.NOT_FOUND, "No such plan");
        }
        Map<String, Object> v = rows.get(0);
        long price = ((Number) v.get("price_minor")).longValue();
        String planKey = String.valueOf(v.get("plan_key"));
        String name = v.get("name") == null ? planKey : String.valueOf(v.get("name"));
        String product = productOf(instituteId);
        // Product plans are sold as "<product>_<key>"; coupons name plans by the website key.
        String key = product != null && planKey.startsWith(product + "_") ? planKey.substring(product.length() + 1)
                : planKey;
        List<OrderPricing.Line> lines = new ArrayList<>();
        lines.add(new OrderPricing.Line(OrderPricing.Kind.PLAN, name + " plan", price));
        long setup = setupFees.dueMinor(instituteId);
        if (setup > 0) {
            lines.add(new OrderPricing.Line(OrderPricing.Kind.SETUP, ProductSetupFeeService.LABEL, setup));
        }
        return new Checkout(coupons.price(instituteId, product, key, lines, couponCode), name, key, product);
    }

    /** The checkout dialog's breakdown: lines, GST at 18%, total, and what became of the code. */
    public Map<String, Object> quote(String instituteId, String planVersionId, String couponCode) {
        Checkout c = forPlan(instituteId, planVersionId, couponCode);
        List<Map<String, Object>> lines = new ArrayList<>();
        long base = 0, tax = 0;
        for (OrderPricing.PricedLine l : c.priced().lines()) {
            long t = BigDecimal.valueOf(l.baseMinor()).multiply(GST).setScale(0, RoundingMode.HALF_UP).longValue();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", l.kind().name());
            m.put("label", l.label());
            m.put("list_inr", rupees(l.listMinor()));
            m.put("discount_inr", rupees(l.discountMinor()));
            m.put("base_inr", rupees(l.baseMinor()));
            m.put("tax_inr", rupees(t));
            m.put("total_inr", rupees(l.baseMinor() + t));
            lines.add(m);
            base += l.baseMinor();
            tax += t;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("plan_name", c.planName());
        out.put("plan_key", c.planKey());
        out.put("lines", lines);
        out.put("coupon", vacademy.io.admin_core_service.features.credits.service.ProductPagesTopUpService
                .couponOut(c.priced(), couponCode));
        out.put("base_inr", rupees(base));
        out.put("tax_inr", rupees(tax));
        out.put("total_inr", rupees(base + tax));
        return out;
    }

    String productOf(String instituteId) {
        return jdbc.query("SELECT product FROM institutes WHERE id = ?", (rs, n) -> rs.getString(1), instituteId)
                .stream().filter(StringUtils::hasText).map(p -> p.toLowerCase(Locale.ROOT)).findFirst().orElse(null);
    }

    static BigDecimal rupees(long minor) {
        return BigDecimal.valueOf(minor).movePointLeft(2);
    }
}

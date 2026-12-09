package vacademy.io.admin_core_service.features.invoice.util;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;

/**
 * Tax added on top of the listed price at checkout.
 *
 * <p>Off unless {@code INVOICE_SETTING.addTaxAtCheckout} is true. The rate is the sum of the
 * institute's tax components (CGST 9 + SGST 9 = 18%), taken from the package type's own list
 * when it has one and from the default list otherwise, which is the same choice the invoice
 * makes. An invoice then carves exactly this tax back out of the amount paid, so the charge
 * and the invoice agree.
 */
public final class CheckoutTax {

    public static final String SETTING_KEY = "addTaxAtCheckout";

    /**
     * Written on the gateway payment log of a multi-item cart order whose lines were charged with
     * tax on top, so the invoice reads each line's own payment amount instead of pricing it from
     * the plan.
     */
    public static final String ORDER_MARK = "checkoutTaxAdded";

    /** True when {@code paymentSpecificData} (JSON) carries {@link #ORDER_MARK}. */
    public static boolean isMarked(String paymentSpecificData) {
        return paymentSpecificData != null && paymentSpecificData.contains("\"" + ORDER_MARK + "\":true");
    }

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private CheckoutTax() {
    }

    /** Total rate as a fraction (0.18), or zero when the setting is off or no component has a rate. */
    public static BigDecimal rateFraction(Map<String, Object> invoiceSettings, String packageType) {
        if (invoiceSettings == null || !Boolean.TRUE.equals(invoiceSettings.get(SETTING_KEY))) {
            return BigDecimal.ZERO;
        }
        Object country = invoiceSettings.get("country");
        if (!(country instanceof Map<?, ?> countryMap)) {
            return BigDecimal.ZERO;
        }
        List<?> components = list(countryMap.get("taxComponents"));
        if (packageType != null && countryMap.get("taxComponentsByPackageType") instanceof Map<?, ?> byType) {
            List<?> forType = list(byType.get(packageType));
            if (!forType.isEmpty()) {
                components = forType;
            }
        }
        BigDecimal percent = BigDecimal.ZERO;
        for (Object component : components) {
            if (component instanceof Map<?, ?> map && map.get("rate") != null) {
                try {
                    BigDecimal rate = new BigDecimal(map.get("rate").toString().trim());
                    if (rate.signum() > 0) {
                        percent = percent.add(rate);
                    }
                } catch (NumberFormatException ignored) {
                    // A rate that is not a number adds nothing, as on the invoice.
                }
            }
        }
        return percent.divide(HUNDRED, 10, RoundingMode.HALF_UP);
    }

    /** {@code net} plus tax at {@code rateFraction}, to the paisa. Unchanged when there is no tax or no amount. */
    public static double gross(double net, BigDecimal rateFraction) {
        if (net <= 0 || rateFraction == null || rateFraction.signum() <= 0) {
            return net;
        }
        return BigDecimal.valueOf(net).multiply(BigDecimal.ONE.add(rateFraction))
                .setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private static List<?> list(Object value) {
        return value instanceof List<?> list ? list : List.of();
    }
}

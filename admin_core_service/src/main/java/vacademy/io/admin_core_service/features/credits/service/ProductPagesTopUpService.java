package vacademy.io.admin_core_service.features.credits.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.credits.dto.CreditPackPurchaseResponseDTO;
import vacademy.io.admin_core_service.features.credits.dto.PagesOfferDTO;
import vacademy.io.admin_core_service.features.credits.dto.TaxBreakup;
import vacademy.io.admin_core_service.features.credits.util.CurrencyResolver;
import vacademy.io.admin_core_service.features.product_config.dto.ProductPlanAccessDTO;
import vacademy.io.admin_core_service.features.product_config.service.ProductPlanAccessService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import vacademy.io.admin_core_service.features.platform_billing.coupon.OrderPricing;
import java.util.Map;

/**
 * Pages a product workspace buys on top of what it has (Evalezy: 1 credit checks 1 page).
 *
 * <p>Without a plan the price is the product's pay-as-you-go price (product settings,
 * {@code extra_credit_price_inr}: Rs 1 a page). With a live plan it is that plan's own
 * per-page price plus {@link #TOP_UP_MARKUP_PERCENT}%, never more than the pay-as-you-go price,
 * so a plan holder always tops up cheaper than someone with no plan. Any quantity from
 * {@link #MIN_PAGES}; the pages go to the workspace's credit balance and do not expire.
 *
 * <p>The order itself is an ordinary credit purchase ({@link CreditPackService#createCustomOrder}):
 * Razorpay payment link, credits granted by the webhook, GST invoice.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductPagesTopUpService {

    public static final int MIN_PAGES = 500;
    public static final int MAX_PAGES = 5_000_000;
    public static final int TOP_UP_MARKUP_PERCENT = 15;
    /** Same SAC as the credit packs: these are the same credits. */
    static final String SAC_CODE = "998313";
    static final String CODE_SUFFIX = "_PAGES";

    private final ProductPlanAccessService planAccessService;
    private final CreditPackService creditPackService;
    private final vacademy.io.admin_core_service.features.platform_billing.coupon.PlatformCouponService coupons;
    private final vacademy.io.admin_core_service.features.platform_billing.coupon.ProductSetupFeeService setupFees;

    record Price(String basis, BigDecimal perPage, ProductPlanAccessDTO access) {
    }

    public PagesOfferDTO offer(String instituteId) {
        ProductPlanAccessDTO access = planAccessService.access(instituteId);
        if (access == null || ProductPlanAccessDTO.STATUS_NONE.equals(access.getStatus())) {
            return PagesOfferDTO.builder().available(false).unavailableReason("NOT_A_PRODUCT_WORKSPACE").build();
        }
        String currency = creditPackService.currencyOf(instituteId);
        if (!CurrencyResolver.INR.equalsIgnoreCase(currency)) {
            return PagesOfferDTO.builder().product(access.getProduct()).available(false)
                    .unavailableReason("INR_ONLY").currency(currency).build();
        }
        Price price = price(access);
        Integer taxBps = null;
        try {
            TaxBreakup tax = creditPackService.previewTax(instituteId, baseAmountMinor(MIN_PAGES, price.perPage()));
            taxBps = tax.getCgstRateBps() + tax.getSgstRateBps() + tax.getIgstRateBps();
        } catch (Exception e) {
            log.debug("[pages-top-up] tax preview unavailable for {}: {}", instituteId, e.getMessage());
        }
        return PagesOfferDTO.builder()
                .product(access.getProduct())
                .available(true)
                .basis(price.basis())
                .planKey(PagesOfferDTO.BASIS_PLAN_TOP_UP.equals(price.basis()) ? access.getPlanKey() : null)
                .planName(PagesOfferDTO.BASIS_PLAN_TOP_UP.equals(price.basis()) ? access.getPlanName() : null)
                .currency(currency)
                .pricePerPage(price.perPage())
                .minPages(MIN_PAGES)
                .maxPages(MAX_PAGES)
                .topUpMarkupPercent(PagesOfferDTO.BASIS_PLAN_TOP_UP.equals(price.basis()) ? TOP_UP_MARKUP_PERCENT : null)
                .taxRateBps(taxBps)
                .setupFeeDueInr((int) (setupFees.dueMinor(instituteId) / 100))
                .build();
    }

    /** What a purchase of this many pages costs, line by line, with a coupon (optional). */
    public Map<String, Object> quote(String instituteId, Integer pages, String couponCode) {
        Order order = order(instituteId, pages, couponCode);
        List<Map<String, Object>> lines = new java.util.ArrayList<>();
        long base = 0, tax = 0;
        for (OrderPricing.PricedLine l : order.priced().lines()) {
            if (l.baseMinor() <= 0 && l.kind() == OrderPricing.Kind.SETUP) {
                lines.add(line(l, 0));
                continue;
            }
            TaxBreakup t = creditPackService.previewTax(instituteId, l.baseMinor());
            lines.add(line(l, t.getTaxAmountMinor()));
            base += l.baseMinor();
            tax += t.getTaxAmountMinor();
        }
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("pages", order.pages());
        out.put("price_per_page", order.price().perPage());
        out.put("basis", order.price().basis());
        out.put("lines", lines);
        out.put("coupon", couponOut(order.priced(), couponCode));
        out.put("base_inr", rupees(base));
        out.put("tax_inr", rupees(tax));
        out.put("total_inr", rupees(base + tax));
        return out;
    }

    record Order(int pages, Price price, String product, OrderPricing.Result priced) {
    }

    /** The lines of a page purchase: the pages, and the setup charge on a first payment; a coupon on top. */
    Order order(String instituteId, Integer pages, String couponCode) {
        if (pages == null || pages < MIN_PAGES || pages > MAX_PAGES) {
            throw new VacademyException("Pages must be between " + MIN_PAGES + " and " + MAX_PAGES);
        }
        ProductPlanAccessDTO access = planAccessService.access(instituteId);
        if (access == null || ProductPlanAccessDTO.STATUS_NONE.equals(access.getStatus())) {
            throw new VacademyException("Pages can be bought in a product workspace only");
        }
        Price price = price(access);
        List<OrderPricing.Line> lines = new java.util.ArrayList<>();
        lines.add(new OrderPricing.Line(OrderPricing.Kind.PAGES, pages + " pages of checking",
                baseAmountMinor(pages, price.perPage())));
        long setup = setupFees.dueMinor(instituteId);
        if (setup > 0) {
            lines.add(new OrderPricing.Line(OrderPricing.Kind.SETUP,
                    vacademy.io.admin_core_service.features.platform_billing.coupon.ProductSetupFeeService.LABEL, setup));
        }
        OrderPricing.Result priced = coupons.price(instituteId, access.getProduct(), null, lines, couponCode);
        return new Order(pages, price, access.getProduct(), priced);
    }

    static Map<String, Object> line(OrderPricing.PricedLine l, long taxMinor) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("kind", l.kind().name());
        m.put("label", l.label());
        m.put("list_inr", rupees(l.listMinor()));
        m.put("discount_inr", rupees(l.discountMinor()));
        m.put("base_inr", rupees(l.baseMinor()));
        m.put("tax_inr", rupees(taxMinor));
        m.put("total_inr", rupees(l.baseMinor() + taxMinor));
        return m;
    }

    /** {code, applied, message, discount_inr}: what became of the code the buyer typed; null without one. */
    public static Map<String, Object> couponOut(OrderPricing.Result priced, String couponCode) {
        String code = OrderPricing.normalize(couponCode);
        if (code.isEmpty()) return null;
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("code", code);
        m.put("applied", priced.coupon() != null && priced.discountMinor() > 0);
        m.put("message", priced.refusal() != null ? priced.refusal().message
                : priced.discountMinor() > 0 ? "Coupon applied" : OrderPricing.Refusal.NOT_FOR_THIS.message);
        m.put("discount_inr", rupees(priced.discountMinor()));
        return m;
    }

    static BigDecimal rupees(long minor) {
        return BigDecimal.valueOf(minor).movePointLeft(2);
    }

    public CreditPackPurchaseResponseDTO purchase(String instituteId, Integer pages, UserDTO buyer,
            String returnUrl, String buyerGstin, String buyerStateCode) {
        return purchase(instituteId, pages, null, buyer, returnUrl, buyerGstin, buyerStateCode);
    }

    /**
     * Pages (and, on a workspace's first payment, the setup charge) on one payment link. A code the
     * buyer typed that does not apply is refused, so nobody pays a price they did not expect.
     */
    public CreditPackPurchaseResponseDTO purchase(String instituteId, Integer pages, String couponCode, UserDTO buyer,
            String returnUrl, String buyerGstin, String buyerStateCode) {
        Order order = order(instituteId, pages, couponCode);
        if (order.priced().refusal() != null) {
            throw new VacademyException(org.springframework.http.HttpStatus.BAD_REQUEST, order.priced().refusal().message);
        }
        String product = order.product();
        String label = pages + " pages of checking";
        List<CreditPackService.PricedLine> lines = new java.util.ArrayList<>();
        for (OrderPricing.PricedLine l : order.priced().lines()) {
            if (l.baseMinor() <= 0) continue;
            Map<String, Object> snapshot = new HashMap<>();
            snapshot.put("snapshotKind", l.kind() == OrderPricing.Kind.SETUP ? "setup_fee" : "product_pages");
            snapshot.put("product", product);
            snapshot.put("listMinor", l.listMinor());
            snapshot.put("discountMinor", l.discountMinor());
            snapshot.put("priceMinor", l.baseMinor());
            if (order.priced().coupon() != null) snapshot.put("coupon", order.priced().coupon().code());
            if (l.kind() == OrderPricing.Kind.SETUP) {
                lines.add(new CreditPackService.PricedLine(l.baseMinor(), new CreditPackService.OrderLine(null,
                        SETUP_CODE, BigDecimal.ZERO, SAC_CODE, withCoupon(l.label(), l, order.priced()),
                        "One-time setup and support", snapshot,
                        vacademy.io.admin_core_service.features.platform_billing.enums.PlatformPaymentItemKind.SETUP_FEE)));
            } else {
                snapshot.put("pages", pages);
                snapshot.put("pricePerPage", order.price().perPage().toPlainString());
                snapshot.put("basis", order.price().basis());
                lines.add(new CreditPackService.PricedLine(l.baseMinor(), new CreditPackService.OrderLine(null,
                        code(product), BigDecimal.valueOf(pages), SAC_CODE,
                        withCoupon(label + " (" + pages + " AI credits)", l, order.priced()), label, snapshot,
                        vacademy.io.admin_core_service.features.platform_billing.enums.PlatformPaymentItemKind.PRODUCT_PAGES)));
            }
        }
        CreditPackPurchaseResponseDTO out = creditPackService.createCustomOrder(instituteId, buyer, returnUrl,
                buyerGstin, buyerStateCode, lines);
        coupons.recordPending(order.priced(), instituteId, out.getPlatformPaymentId(), null);
        return out;
    }

    static final String SETUP_CODE = "SETUP_FEE";

    /** "500 pages of checking (500 AI credits), coupon WELCOME: Rs 100.00 off" when a coupon took something off. */
    static String withCoupon(String text, OrderPricing.PricedLine l, OrderPricing.Result priced) {
        if (priced.coupon() == null || l.discountMinor() <= 0) return text;
        String out = text + ", coupon " + priced.coupon().code() + ": Rs "
                + rupees(l.discountMinor()).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString() + " off";
        return out.length() <= 255 ? out : out.substring(0, 255);
    }

    static String code(String product) {
        return (product == null ? "PRODUCT" : product.toUpperCase(java.util.Locale.ROOT)) + CODE_SUFFIX;
    }

    /** The price of one page for this workspace, before GST. */
    static Price price(ProductPlanAccessDTO access) {
        BigDecimal payg = access.getExtraCreditPriceInr() != null && access.getExtraCreditPriceInr().signum() > 0
                ? access.getExtraCreditPriceInr() : BigDecimal.ONE;
        boolean onPlan = ProductPlanAccessDTO.STATUS_PLAN.equals(access.getStatus())
                && access.getPlanPriceInr() != null && access.getPlanPriceInr() > 0
                && access.getPlanCredits() != null && access.getPlanCredits() > 0;
        if (!onPlan) {
            return new Price(PagesOfferDTO.BASIS_PAY_AS_YOU_GO, payg.setScale(4, RoundingMode.HALF_UP), access);
        }
        BigDecimal planRate = BigDecimal.valueOf(access.getPlanPriceInr())
                .divide(BigDecimal.valueOf(access.getPlanCredits()), 8, RoundingMode.HALF_UP);
        BigDecimal topUp = planRate.multiply(BigDecimal.valueOf(100 + TOP_UP_MARKUP_PERCENT))
                .divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);
        // A plan holder never pays more per page than someone with no plan.
        return new Price(PagesOfferDTO.BASIS_PLAN_TOP_UP, topUp.min(payg.setScale(4, RoundingMode.HALF_UP)), access);
    }

    /** pages x price, in paise, rounded to the nearest paisa. */
    static long baseAmountMinor(int pages, BigDecimal perPage) {
        return perPage.multiply(BigDecimal.valueOf(pages)).multiply(BigDecimal.valueOf(100))
                .setScale(0, RoundingMode.HALF_UP).longValueExact();
    }
}

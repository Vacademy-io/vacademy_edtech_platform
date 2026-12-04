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
                .build();
    }

    public CreditPackPurchaseResponseDTO purchase(String instituteId, Integer pages, UserDTO buyer,
            String returnUrl, String buyerGstin, String buyerStateCode) {
        if (pages == null || pages < MIN_PAGES || pages > MAX_PAGES) {
            throw new VacademyException("Pages must be between " + MIN_PAGES + " and " + MAX_PAGES);
        }
        ProductPlanAccessDTO access = planAccessService.access(instituteId);
        if (access == null || ProductPlanAccessDTO.STATUS_NONE.equals(access.getStatus())) {
            throw new VacademyException("Pages can be bought in a product workspace only");
        }
        Price price = price(access);
        long baseMinor = baseAmountMinor(pages, price.perPage());
        String product = access.getProduct();
        String label = pages + " pages of checking";
        Map<String, Object> snapshot = new HashMap<>();
        snapshot.put("snapshotKind", "product_pages");
        snapshot.put("product", product);
        snapshot.put("pages", pages);
        snapshot.put("pricePerPage", price.perPage().toPlainString());
        snapshot.put("basis", price.basis());
        snapshot.put("planKey", access.getPlanKey());
        snapshot.put("priceMinor", baseMinor);
        return creditPackService.createCustomOrder(instituteId, buyer, returnUrl, buyerGstin, buyerStateCode,
                baseMinor, new CreditPackService.OrderLine(null, code(product), BigDecimal.valueOf(pages), SAC_CODE,
                        label + " (" + pages + " AI credits)", label, snapshot,
                        vacademy.io.admin_core_service.features.platform_billing.enums.PlatformPaymentItemKind.PRODUCT_PAGES));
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

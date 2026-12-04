package vacademy.io.admin_core_service.features.credits.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

/**
 * What a product workspace (Evalezy) pays to add pages (1 credit checks 1 page): the price of
 * one page before GST and how few it may buy. {@code basis} says where the price comes from.
 */
@Data
@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class PagesOfferDTO {
    /** No plan: the product's pay-as-you-go price. */
    public static final String BASIS_PAY_AS_YOU_GO = "PAY_AS_YOU_GO";
    /** A plan is live: its per-page price plus the top-up markup. */
    public static final String BASIS_PLAN_TOP_UP = "PLAN_TOP_UP";

    private String product;
    private boolean available;
    /** Why not, when unavailable (not a product workspace, billed outside India). */
    private String unavailableReason;
    private String basis;
    private String planKey;
    private String planName;
    private String currency;
    /** Rupees for one page, before GST. Up to 4 decimals (a plan top-up is not a round number). */
    private BigDecimal pricePerPage;
    private Integer minPages;
    private Integer maxPages;
    /** Percent added to the plan's per-page price for a top-up; null on pay-as-you-go. */
    private Integer topUpMarkupPercent;
    /** GST rate in basis points (1800 = 18%), as it will be charged for this buyer. */
    private Integer taxRateBps;
    /** Rupees before GST added once to this workspace's first payment; 0 = not due (already paid once). */
    private Integer setupFeeDueInr;
}

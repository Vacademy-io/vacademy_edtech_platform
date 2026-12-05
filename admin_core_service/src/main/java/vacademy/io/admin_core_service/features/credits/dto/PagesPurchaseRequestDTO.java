package vacademy.io.admin_core_service.features.credits.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

/** Buy a number of pages for a product workspace. The price is worked out on the server. */
@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class PagesPurchaseRequestDTO {
    private String instituteId;
    private Integer pages;
    /** Where Razorpay sends the browser back (see CreditPackPurchaseRequestDTO.returnUrl). */
    private String returnUrl;
    private String buyerGstin;
    private String buyerStateCode;
    /** A platform coupon (optional). */
    private String couponCode;
}

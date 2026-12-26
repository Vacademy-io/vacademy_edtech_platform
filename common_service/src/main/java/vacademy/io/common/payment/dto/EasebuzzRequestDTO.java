package vacademy.io.common.payment.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Gateway-specific request data for Easebuzz payments ({@code easebuzz_request}).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class EasebuzzRequestDTO {

    /**
     * Page the learner comes back to after paying ({@code return_url}). The backend adds
     * {@code orderId}, {@code instituteId} and {@code vendor=EASEBUZZ} to it. When blank, the
     * institute's learner portal {@code /payment-result} page is used.
     */
    private String returnUrl;

    /** Mobile number typed at checkout ({@code contact}); used when the account has none. */
    private String contact;
}

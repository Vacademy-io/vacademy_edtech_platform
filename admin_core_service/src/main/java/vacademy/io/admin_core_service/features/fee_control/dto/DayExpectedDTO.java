package vacademy.io.admin_core_service.features.fee_control.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

/** The collection of a day per payment mode, as computed by the server. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class DayExpectedDTO {
    private List<ModeTotalDTO> totals;
    private BigDecimal totalAmount;
    private int paymentCount;
    /** Cash that should be in hand: cash collected, less cash refunded that day when there is any. */
    private BigDecimal expectedCash;
    private List<String> currencies;
    /** Present only when cash was refunded that day: the cash collected before refunds. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private BigDecimal cashCollected;
    /** Present only when cash was refunded that day: the cash paid back out. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private BigDecimal cashRefunded;
}

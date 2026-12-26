package vacademy.io.admin_core_service.features.fee_control.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Collected, refunded and net for a date range, on the same footing as day close: the same
 * centres, the same business dates and the same payments. {@code collected} is hand-recorded
 * payments that are paid; {@code returned} is those returned unpaid (in neither collected nor
 * refunded); {@code refunded} is completed refunds by the day the money went back;
 * {@code net} is collected less the refunds of those payments ({@code refundedOutsideCollected}
 * is the part of refunded that belongs to payments not counted in collected). {@code byCentre}
 * carries the same figures per centre; {@code rows} is refunds per day, centre and mode.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class RefundSummaryDTO {
    private String instituteId;
    private LocalDate from;
    private LocalDate to;
    private String timeZone;
    private BigDecimal collected;
    private int collectedCount;
    private List<ModeTotalDTO> collectedModes;
    private BigDecimal refunded;
    /** The number of refunds; the same as {@code refundedCount}, kept under its first name. */
    private int count;
    private int refundedCount;
    private BigDecimal refundedOutsideCollected;
    private BigDecimal net;
    private BigDecimal returned;
    private int returnedCount;
    private List<RefundTotalDTO> byCentre;
    private List<RefundTotalDTO> rows;
}

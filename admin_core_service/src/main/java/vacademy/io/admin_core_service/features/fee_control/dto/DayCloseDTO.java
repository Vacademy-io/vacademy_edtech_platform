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

/** A close of one day for one centre ({@code subOrgId} null = the institute itself). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class DayCloseDTO {
    private String id;
    private String instituteId;
    private String subOrgId;
    private LocalDate businessDate;
    /** CLOSED or REOPENED. */
    private String status;
    private DayExpectedDTO expected;
    private BigDecimal expectedCash;
    private BigDecimal countedCash;
    /** Counted minus expected cash; null when no count was given. */
    private BigDecimal variance;
    private BigDecimal depositAmount;
    private String depositReference;
    private String note;
    private String closedByUserId;
    private LocalDateTime closedAt;
    private String reopenedByUserId;
    private LocalDateTime reopenedAt;
    private String reopenReason;
}

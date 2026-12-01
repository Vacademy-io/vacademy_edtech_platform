package vacademy.io.admin_core_service.features.fee_management.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CollectionDashboardResponseDTO {

    private BigDecimal projectedRevenue;
    private BigDecimal expectedToDate;
    private BigDecimal collectedToDate;
    private BigDecimal totalOverdue;
    /**
     * Money refunded to learners to date, for the centres asked for (not narrowed by session or
     * fee type). Beside {@code collectedToDate}, never taken off it here. Left out of the JSON
     * for an institute that has refunded nothing.
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private BigDecimal refundedToDate;

    private List<ClassWiseBreakdownDTO> classWiseBreakdown;
    private List<PaymentModeBreakdownDTO> paymentModeBreakdown;

    /**
     * The four summary figures per centre of the bill, with one row (subOrgId null, name
     * "No centre") for bills that belong to none; the rows add up to the summary. Left out of
     * the JSON for an institute none of whose bills has a centre.
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private List<CentreWiseBreakdownDTO> centreWiseBreakdown;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CentreWiseBreakdownDTO {
        private String subOrgId;
        private String subOrgName;
        private BigDecimal projectedRevenue;
        private BigDecimal expectedToDate;
        private BigDecimal collectedToDate;
        private BigDecimal overdue;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ClassWiseBreakdownDTO {
        private String packageSessionId;
        private String className;
        private BigDecimal projectedRevenue;
        private BigDecimal expectedToDate;
        private BigDecimal collectedToDate;
        private BigDecimal overdue;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PaymentModeBreakdownDTO {
        private String vendor;
        private BigDecimal amount;
    }
}

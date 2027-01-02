package vacademy.io.admin_core_service.features.audience.dto.reports;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * GET /v1/reports/centre-performance. Leads are people who enquired in the window, enrolments are
 * the window's admissions (per student x month, as on the Admissions and Sources reports), and the
 * rate is one over the other, so it can pass 100% when older leads join.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class CentrePerformanceReportDTO {

    /** Every centre the caller may see, most leads first; the no-centre row last, when it has figures. */
    private List<Row> rows;
    private Row totals;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Row {
        /** Null on the row of leads and enrolments of no centre, and on the totals. */
        private String centreId;
        private String centreName;
        private long leads;
        private long enrolments;
        /** Enrolments / leads as a percentage, one decimal; null when there are no leads. */
        private Double conversionRate;
        /** Null on the totals. */
        private List<SourceRow> sources;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SourceRow {
        private String sourceType;
        /** Set when sourceType is the leads' campaign type (see ReportSourceSql). */
        private String campaignType;
        private long leads;
        private long enrolments;
        private Double conversionRate;
    }
}

package vacademy.io.admin_core_service.features.audience.dto.reports;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * GET /v1/reports/loss-reasons — why leads closed on a stage (default LOST): the leads SUBMITTED
 * in the window whose current status rolls up to the stage, split by sub-status (the reason).
 * Each person counts once (their newest in-window response), so
 * total = no_reason + sum(reasons.count) = sum(breakdown.count).
 *
 * no_reason — leads sitting on the stage itself (or only on the profile mirror), no sub-status.
 * reasons   — sub-statuses of the stage with count above zero, in display order. Excludes the
 *             no-reason bucket.
 * breakdown — one row per dimension x reason. status_key = stage_key for no-reason rows. Empty
 *             when group_by is NONE.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class LossReasonReportDTO {

    private String stageKey;
    private String stageLabel;
    private String groupBy;   // NONE | COUNSELLOR | SOURCE | AUDIENCE
    private long total;
    private long noReason;
    private List<Reason> reasons;
    private List<BreakdownRow> breakdown;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Reason {
        private String statusKey;
        private String label;
        private String color;
        private long count;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class BreakdownRow {
        private String dimensionId;
        private String dimensionLabel;
        private String statusKey;
        private long count;
    }
}

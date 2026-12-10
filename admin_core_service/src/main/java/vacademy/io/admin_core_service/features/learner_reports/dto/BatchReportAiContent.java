package vacademy.io.admin_core_service.features.learner_reports.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;

/** The AI part of a batch report, or of one learner's copy of it. Plain text throughout. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class BatchReportAiContent {

    public static final String AI_SUMMARY = "AI_SUMMARY";
    public static final String AI_INSIGHTS = "AI_INSIGHTS";
    public static final String AI_RETEACH = "AI_RETEACH";
    public static final String AI_NEXT_STEPS = "AI_NEXT_STEPS";

    /** The period the analysis was made for, when it is not the period of the report. */
    private LocalDate coversFrom;
    private LocalDate coversTo;

    private String headline;
    private String summary;
    private List<String> insights;
    /** Topics to teach again, with how; only in the batch copy. */
    private List<Item> reteach;
    private List<Item> nextSteps;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Item {
        /** HIGH, MEDIUM or LOW; null for topics to teach again. */
        private String priority;
        private String area;
        private String suggestion;
    }
}

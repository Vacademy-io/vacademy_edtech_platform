package vacademy.io.admin_core_service.features.slide.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * One SCORM attempt of a learner on a slide, with the per-question results the
 * package reported through cmi.interactions. Read-only view for staff.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScormLearnerAnswersDTO {

    @JsonProperty("attempt_number")
    private Integer attemptNumber;

    @JsonProperty("completion_status")
    private String completionStatus;

    @JsonProperty("success_status")
    private String successStatus;

    @JsonProperty("score_raw")
    private Double scoreRaw;

    @JsonProperty("score_min")
    private Double scoreMin;

    @JsonProperty("score_max")
    private Double scoreMax;

    @JsonProperty("score_scaled")
    private Double scoreScaled;

    @JsonProperty("total_time")
    private String totalTime;

    @JsonProperty("updated_at")
    private Long updatedAt;

    @JsonProperty("interactions")
    private List<Interaction> interactions;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Interaction {

        /** Position of the latest record of this question in cmi.interactions. */
        @JsonProperty("index")
        private Integer index;

        @JsonProperty("id")
        private String id;

        /** choice, fill-in, matching, numeric, true-false, ... as the package sent it. */
        @JsonProperty("type")
        private String type;

        /** Question text; only some authoring tools send it. */
        @JsonProperty("description")
        private String description;

        @JsonProperty("learner_response")
        private String learnerResponse;

        /** All correct_responses.N.pattern values; empty when the package sent none. */
        @JsonProperty("correct_responses")
        private List<String> correctResponses;

        /** correct / incorrect / neutral / unanticipated, or a number; SCORM 1.2 "wrong" is mapped to incorrect. */
        @JsonProperty("result")
        private String result;

        @JsonProperty("weighting")
        private String weighting;

        @JsonProperty("latency")
        private String latency;

        @JsonProperty("timestamp")
        private String timestamp;

        /** How many times the package recorded this question (retries). */
        @JsonProperty("tries")
        private Integer tries;
    }
}

package vacademy.io.admin_core_service.features.onboarding.interview;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Builder;
import lombok.Data;

import java.util.Date;

@Data
@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class OnboardingInterviewDTO {
    private String stepInstanceId;
    private String title;
    /** TO_BOOK | SCHEDULED | AWAITING_DECISION | DECIDED */
    private String state;
    private String instructions;
    /** Times can be picked on a booking page. */
    private boolean canPickTime;
    private Integer durationMinutes;
    private String timezone;
    private Integer bookingHorizonDays;
    private Date startsAt;
    private Date endsAt;
    /** The host still has to accept the time. */
    private boolean awaitingApproval;
    private String place;
    private String link;
    private String hostName;

    /** Staff only, all below. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Double score;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Double maxScore;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String note;
    private boolean canEdit;
}

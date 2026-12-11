package vacademy.io.admin_core_service.features.onboarding.exam;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Builder;
import lombok.Data;

import java.util.Date;

@Data
@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class OnboardingExamDTO {
    private String stepInstanceId;
    private String title;
    /** ONLINE | IN_PERSON */
    private String mode;
    /** PREPARING | NOT_TAKEN | MARKING | BELOW_PASS | PASSED | LET_THROUGH */
    private String state;
    private String instructions;
    private String assessmentId;
    private String assessmentName;
    private Date opensAt;
    private Date closesAt;

    /** Staff only, all below: how somebody did is for the institute to tell them. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Double marks;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Double maxMarks;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Double percent;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Double passPercent;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String letThroughReason;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Boolean registrationFailed;
    private boolean canEdit;
}

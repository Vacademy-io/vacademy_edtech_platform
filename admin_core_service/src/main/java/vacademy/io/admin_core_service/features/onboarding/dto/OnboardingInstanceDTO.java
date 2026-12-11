package vacademy.io.admin_core_service.features.onboarding.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;

import java.util.Date;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class OnboardingInstanceDTO {
    private String id;
    private String flowId;
    private String instituteId;
    private String subjectUserId;
    /** Set by LearnerOnboardingController only, and only when the caller isn't the subject
     *  themself (a parent viewing/acting on a linked child's instance) -- lets a parent with
     *  multiple children tell their onboarding cards apart. Null everywhere else. */
    private String subjectFullName;
    /** Set once a "filled by a parent" step resolves the real student -- null until then. */
    private String resolvedSubjectUserId;
    /** Populated by the controller (needs an AuthService lookup) when resolvedSubjectUserId is set. */
    private String resolvedSubjectName;
    private String resolvedSubjectEmail;
    private String currentStepId;
    private String status;
    private String startedBy;
    private Date startedAt;
    private Date completedAt;
    /** Staff only: why the run was ended early. */
    private String stopReason;

    private List<OnboardingStepInstanceDTO> stepInstances;

    /** The four below are filled by OnboardingRunDetails, for lists of runs. */
    private String flowName;
    /** Steps of the flow this run has not reached yet. Empty once the run is over. */
    private List<UpcomingStep> upcomingSteps;
    /** Null when the run is not an application. */
    private Application application;
    /** Learner side only: the subject already has a place in a batch here. */
    private Boolean alreadyEnrolled;

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record UpcomingStep(String stepName, String stepType) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Application(long number, String intakeName, List<String> courses) {
    }

    public static OnboardingInstanceDTO fromEntity(OnboardingInstance instance) {
        return OnboardingInstanceDTO.builder()
                .id(instance.getId())
                .flowId(instance.getFlowId())
                .instituteId(instance.getInstituteId())
                .subjectUserId(instance.getSubjectUserId())
                .resolvedSubjectUserId(instance.getResolvedSubjectUserId())
                .currentStepId(instance.getCurrentStepId())
                .status(instance.getStatus())
                .startedBy(instance.getStartedBy())
                .startedAt(instance.getStartedAt())
                .completedAt(instance.getCompletedAt())
                .build();
    }
}

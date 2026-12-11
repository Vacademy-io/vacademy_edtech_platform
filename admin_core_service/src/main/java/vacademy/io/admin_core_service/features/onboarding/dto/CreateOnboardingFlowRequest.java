package vacademy.io.admin_core_service.features.onboarding.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class CreateOnboardingFlowRequest {
    private String name;
    private String description;
    private String startMode; // MANUAL, AUTO, BOTH
    /** Null = everyone; an empty object = everyone. */
    private OnboardingAudienceRuleDTO audienceRule;
    /** Null = by hand only; an empty object = by hand only. */
    private OnboardingStartRuleDTO startRule;
}

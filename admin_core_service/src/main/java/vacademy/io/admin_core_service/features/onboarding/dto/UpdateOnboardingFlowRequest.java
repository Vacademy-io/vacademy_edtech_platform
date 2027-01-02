package vacademy.io.admin_core_service.features.onboarding.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class UpdateOnboardingFlowRequest {
    private String name;
    private String description;
    private String status; // DRAFT, ACTIVE, ARCHIVED
    private String startMode;
    /** Null = leave as it is; an empty object = everyone. */
    private OnboardingAudienceRuleDTO audienceRule;
    /** Null = leave as it is; an empty object = by hand only. */
    private OnboardingStartRuleDTO startRule;
}

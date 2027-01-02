package vacademy.io.admin_core_service.features.onboarding.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** What starts a flow on its own. Staff can always start it by hand as well. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonInclude(JsonInclude.Include.NON_EMPTY)
@JsonIgnoreProperties(ignoreUnknown = true)
public class OnboardingStartRuleDTO {
    /** An {@link vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStartEvent} name; null = by hand only. */
    @JsonProperty("on")
    private String on;
    /** The institute's lead status keys; only for LEAD_STATUS_CHANGED. */
    private List<String> leadStatusKeys;
}

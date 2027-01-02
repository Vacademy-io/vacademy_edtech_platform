package vacademy.io.admin_core_service.features.onboarding.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Who a flow is for. Inside one list any value is enough; across lists every one must hold.
 * An empty list does not narrow anything, so an empty rule means everyone.
 *
 * <p>The ids are the institute's own courses, levels, sessions, batches, sub-organisations and
 * lead lists, so a school ("Class 11"), a university ("B.Sc, 2027 intake") and a coaching chain
 * ("Kota branch") all describe their people with what they already set up.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonInclude(JsonInclude.Include.NON_EMPTY)
@JsonIgnoreProperties(ignoreUnknown = true)
public class OnboardingAudienceRuleDTO {
    public static final String NEW = "NEW";
    public static final String RETURNING = "RETURNING";

    private List<String> courseIds;
    private List<String> levelIds;
    private List<String> sessionIds;
    private List<String> packageSessionIds;
    private List<String> subOrgIds;
    private List<String> audienceIds;
    /** NEW (first enrolment here), RETURNING (enrolled here before), or null for both. */
    private String learnerType;
}

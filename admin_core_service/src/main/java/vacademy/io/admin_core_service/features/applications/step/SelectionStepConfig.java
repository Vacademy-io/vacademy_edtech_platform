package vacademy.io.admin_core_service.features.applications.step;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.Map;

/**
 * @param offerValidDays how long a family has to accept; null = no limit
 * @param offerMessage   shown with the offer: what to do next, terms
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record SelectionStepConfig(Integer offerValidDays, String offerMessage) {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    public static SelectionStepConfig of(OnboardingStep step) {
        try {
            if (StringUtils.hasText(step.getStepTypeConfig())) {
                return MAPPER.readValue(step.getStepTypeConfig(), SelectionStepConfig.class);
            }
        } catch (Exception e) {
            // checked on save; an unreadable one has no limit and no message
        }
        return new SelectionStepConfig(null, null);
    }

    public static void requireValid(Map<String, Object> raw) {
        SelectionStepConfig config;
        try {
            config = MAPPER.convertValue(raw == null ? Map.of() : raw, SelectionStepConfig.class);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("The offer settings on this step could not be understood.");
        }
        if (config.offerValidDays() != null && (config.offerValidDays() < 1 || config.offerValidDays() > 365)) {
            throw new InvalidRequestException("An offer must stay open for between 1 and 365 days.");
        }
    }
}

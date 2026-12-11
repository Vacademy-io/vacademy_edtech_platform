package vacademy.io.admin_core_service.features.onboarding.interview;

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
 * @param bookingPageId people pick a time on this booking page; null = staff set the time by hand
 * @param instructions  for the family: what to bring, who will come
 * @param place         where, when staff set the time by hand
 * @param maxScore      null = no score is asked for
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record InterviewStepConfig(String bookingPageId, String instructions, String place, Double maxScore) {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    public static InterviewStepConfig of(OnboardingStep step) {
        try {
            if (StringUtils.hasText(step.getStepTypeConfig())) {
                return MAPPER.readValue(step.getStepTypeConfig(), InterviewStepConfig.class);
            }
        } catch (Exception e) {
            // checked on save; an unreadable one is an interview set by hand
        }
        return new InterviewStepConfig(null, null, null, null);
    }

    public static void requireValid(Map<String, Object> raw) {
        InterviewStepConfig config;
        try {
            config = MAPPER.convertValue(raw == null ? Map.of() : raw, InterviewStepConfig.class);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("The interview on this step could not be understood.");
        }
        if (config.maxScore() != null && !(config.maxScore() > 0 && config.maxScore() <= 1000)) {
            throw new InvalidRequestException("The highest score must be above zero and at most 1000.");
        }
    }
}

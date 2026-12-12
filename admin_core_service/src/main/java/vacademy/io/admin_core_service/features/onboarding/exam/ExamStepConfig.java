package vacademy.io.admin_core_service.features.onboarding.exam;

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
 * @param mode           ONLINE (an assessment made in Assessments) or IN_PERSON (staff enter the marks)
 * @param assessmentName shown until the assessment itself is read
 * @param passPercent    null = any result lets the person continue
 * @param maxMarks       in person only; staff can change it for one person
 * @param instructions   for the family: what to bring, where to come, how to prepare
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ExamStepConfig(String mode, String assessmentId, String assessmentName, Double passPercent,
                             Double maxMarks, String instructions) {

    public static final String ONLINE = "ONLINE";
    public static final String IN_PERSON = "IN_PERSON";
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    public boolean online() {
        return !IN_PERSON.equals(mode);
    }

    public static ExamStepConfig of(OnboardingStep step) {
        try {
            if (StringUtils.hasText(step.getStepTypeConfig())) {
                return MAPPER.readValue(step.getStepTypeConfig(), ExamStepConfig.class);
            }
        } catch (Exception e) {
            // checked on save
        }
        return new ExamStepConfig(IN_PERSON, null, null, null, null, null);
    }

    public static void requireValid(Map<String, Object> raw) {
        ExamStepConfig config;
        try {
            config = MAPPER.convertValue(raw == null ? Map.of() : raw, ExamStepConfig.class);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("The exam on this step could not be understood.");
        }
        if (!ONLINE.equals(config.mode()) && !IN_PERSON.equals(config.mode())) {
            throw new InvalidRequestException("Choose whether the exam is online or in person.");
        }
        if (config.online() && !StringUtils.hasText(config.assessmentId())) {
            throw new InvalidRequestException("Choose the assessment people should take.");
        }
        if (config.passPercent() != null && !(config.passPercent() >= 0 && config.passPercent() <= 100)) {
            throw new InvalidRequestException("The pass mark must be between 0 and 100 percent.");
        }
        if (config.maxMarks() != null && !(config.maxMarks() > 0 && config.maxMarks() <= 100000)) {
            throw new InvalidRequestException("Total marks must be above zero.");
        }
    }
}

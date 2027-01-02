package vacademy.io.admin_core_service.features.onboarding.task;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * @param instructions what to do, for staff
 * @param checklist    things to tick before the task counts as done; may be empty
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TaskStepConfig(String instructions, List<Item> checklist) {

    static final int MAX_ITEMS = 30;
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Item(String key, String label) {
    }

    public List<Item> items() {
        return checklist == null ? List.of() : checklist;
    }

    public static TaskStepConfig of(OnboardingStep step) {
        try {
            if (StringUtils.hasText(step.getStepTypeConfig())) {
                return MAPPER.readValue(step.getStepTypeConfig(), TaskStepConfig.class);
            }
        } catch (Exception e) {
            // checked on save; an unreadable one is a task without a checklist
        }
        return new TaskStepConfig(null, List.of());
    }

    public static void requireValid(Map<String, Object> raw) {
        TaskStepConfig config;
        try {
            config = MAPPER.convertValue(raw == null ? Map.of() : raw, TaskStepConfig.class);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("The checklist on this step could not be understood.");
        }
        if (config.items().size() > MAX_ITEMS) {
            throw new InvalidRequestException("A checklist can have at most " + MAX_ITEMS + " items.");
        }
        Set<String> keys = new HashSet<>();
        for (Item item : config.items()) {
            if (!StringUtils.hasText(item.label())) throw new InvalidRequestException("Every checklist item needs a name.");
            if (!StringUtils.hasText(item.key()) || !keys.add(item.key())) {
                throw new InvalidRequestException("Two checklist items share the same key.");
            }
        }
    }
}

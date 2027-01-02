package vacademy.io.admin_core_service.features.onboarding.steptype;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;

/** What a step has recorded for one person, kept as JSON on its step instance. */
public final class StepData {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private StepData() {
    }

    public static ObjectNode read(OnboardingStepInstance stepInstance) {
        try {
            if (StringUtils.hasText(stepInstance.getStepData())
                    && MAPPER.readTree(stepInstance.getStepData()) instanceof ObjectNode node) {
                return node;
            }
        } catch (Exception e) {
            // unreadable: treated as nothing recorded yet
        }
        return MAPPER.createObjectNode();
    }

    public static void write(OnboardingStepInstance stepInstance, ObjectNode data) {
        stepInstance.setStepData(data.toString());
    }

    public static String text(ObjectNode data, String key) {
        String value = data.path(key).asText("").trim();
        return value.isEmpty() || "null".equals(value) ? null : value;
    }

    public static Double number(ObjectNode data, String key) {
        return data.path(key).isNumber() ? data.path(key).doubleValue() : null;
    }

    /** A note typed by staff, trimmed and kept to a sane length; null when blank. */
    public static String note(Object raw) {
        if (raw == null) return null;
        String note = String.valueOf(raw).trim();
        return note.isEmpty() ? null : note.length() > 2000 ? note.substring(0, 2000) : note;
    }
}

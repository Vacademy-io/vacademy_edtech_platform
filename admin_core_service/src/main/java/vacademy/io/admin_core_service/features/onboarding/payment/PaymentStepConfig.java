package vacademy.io.admin_core_service.features.onboarding.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.math.BigDecimal;
import java.util.Map;

/**
 * What a payment step asks for. The currency is the institute's own, so it is not stored here.
 *
 * @param title        what the payer sees on the invoice; blank = the step's name
 * @param dueInDays    days to pay, counted from the day the person reaches the step
 * @param instructions shown above the pay button, optional
 */
public record PaymentStepConfig(BigDecimal amount, String title, int dueInDays, String instructions) {

    static final int DEFAULT_DUE_IN_DAYS = 7;
    static final int MAX_DUE_IN_DAYS = 365;
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("99999999.99");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static PaymentStepConfig of(OnboardingStep step) {
        try {
            JsonNode node = StringUtils.hasText(step.getStepTypeConfig())
                    ? MAPPER.readTree(step.getStepTypeConfig()) : MAPPER.createObjectNode();
            PaymentStepConfig config = from(node);
            return StringUtils.hasText(config.title()) ? config
                    : new PaymentStepConfig(config.amount(), step.getStepName(), config.dueInDays(), config.instructions());
        } catch (Exception e) {
            return new PaymentStepConfig(null, step.getStepName(), DEFAULT_DUE_IN_DAYS, null);
        }
    }

    /** Checked when the step is saved, so a flow can never hold a fee that cannot be raised. */
    public static void requireValid(Map<String, Object> raw) {
        PaymentStepConfig config = from(MAPPER.valueToTree(raw == null ? Map.of() : raw));
        requireValidAmount(config.amount());
        if (config.dueInDays() < 0 || config.dueInDays() > MAX_DUE_IN_DAYS) {
            throw new InvalidRequestException("Days to pay must be between 0 and " + MAX_DUE_IN_DAYS + ".");
        }
        if (config.title() != null && config.title().length() > 200) {
            throw new InvalidRequestException("The fee name can be at most 200 characters.");
        }
    }

    public static void requireValidAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new InvalidRequestException("Enter an amount above zero.");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new InvalidRequestException("The amount can have at most two decimal places.");
        }
        if (amount.compareTo(MAX_AMOUNT) > 0) {
            throw new InvalidRequestException("The amount is too large.");
        }
    }

    private static PaymentStepConfig from(JsonNode node) {
        BigDecimal amount = null;
        String rawAmount = node.path("amount").asText("").trim();
        if (!rawAmount.isEmpty()) {
            try {
                amount = new BigDecimal(rawAmount);
            } catch (NumberFormatException ignored) {
                // left null: reported as a missing amount
            }
        }
        return new PaymentStepConfig(amount, text(node, "title"),
                node.path("due_in_days").asInt(DEFAULT_DUE_IN_DAYS), text(node, "instructions"));
    }

    private static String text(JsonNode node, String key) {
        String value = node.path(key).asText("").trim();
        return value.isEmpty() || "null".equals(value) ? null : value;
    }
}

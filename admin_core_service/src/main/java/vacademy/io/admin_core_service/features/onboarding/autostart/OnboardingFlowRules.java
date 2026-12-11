package vacademy.io.admin_core_service.features.onboarding.autostart;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.onboarding.dto.OnboardingAudienceRuleDTO;
import vacademy.io.admin_core_service.features.onboarding.dto.OnboardingStartRuleDTO;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingFlow;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStartEvent;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Set;

/** Reads and writes the two rule documents stored on a flow. */
@Slf4j
public final class OnboardingFlowRules {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> LEARNER_TYPES =
            Set.of(OnboardingAudienceRuleDTO.NEW, OnboardingAudienceRuleDTO.RETURNING);

    /** Stands in for a rule that cannot be read: it must match nobody rather than everybody. */
    private static final OnboardingAudienceRuleDTO NOBODY =
            OnboardingAudienceRuleDTO.builder().packageSessionIds(List.of("unreadable-rule")).build();

    private OnboardingFlowRules() {
    }

    public static OnboardingAudienceRuleDTO audience(OnboardingFlow flow) {
        if (!StringUtils.hasText(flow.getAudienceRule())) return null;
        try {
            return MAPPER.readValue(flow.getAudienceRule(), OnboardingAudienceRuleDTO.class);
        } catch (JsonProcessingException e) {
            log.warn("Unreadable audience_rule on onboarding flow {}", flow.getId());
            return NOBODY;
        }
    }

    public static OnboardingStartRuleDTO start(OnboardingFlow flow) {
        if (!StringUtils.hasText(flow.getStartRule())) return null;
        try {
            return MAPPER.readValue(flow.getStartRule(), OnboardingStartRuleDTO.class);
        } catch (JsonProcessingException e) {
            log.warn("Unreadable start_rule on onboarding flow {}", flow.getId());
            return null;
        }
    }

    /** Null for a rule that narrows nothing, so "everyone" is always stored the same way. */
    public static String toJson(OnboardingAudienceRuleDTO rule) {
        if (rule == null || OnboardingAudienceMatcher.specificity(rule) == 0) return null;
        if (rule.getLearnerType() != null && !LEARNER_TYPES.contains(rule.getLearnerType())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Unknown learner type: " + rule.getLearnerType());
        }
        return write(rule);
    }

    public static String toJson(OnboardingStartRuleDTO rule) {
        if (rule == null || !StringUtils.hasText(rule.getOn())) return null;
        OnboardingStartEvent event;
        try {
            event = OnboardingStartEvent.valueOf(rule.getOn());
        } catch (IllegalArgumentException e) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Unknown start event: " + rule.getOn());
        }
        if (event != OnboardingStartEvent.LEAD_STATUS_CHANGED) {
            rule.setLeadStatusKeys(null);
        } else if (rule.getLeadStatusKeys() == null || rule.getLeadStatusKeys().isEmpty()) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Choose at least one lead status");
        }
        return write(rule);
    }

    private static String write(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "The flow rule could not be saved");
        }
    }
}

package vacademy.io.admin_core_service.features.onboarding.autostart;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import vacademy.io.admin_core_service.features.institute.enums.SettingKeyEnums;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.onboarding.dto.OnboardingAudienceRuleDTO;
import vacademy.io.admin_core_service.features.onboarding.dto.OnboardingStartRuleDTO;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingFlow;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStartEvent;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingFlowRepository;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingInstanceService;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Starts a flow when something it waits for happens. Runs off the request thread and swallows
 * its own failures: an onboarding problem must never break an enrolment, a payment or a lead.
 *
 * <p>AFTER_COMPLETION, not AFTER_COMMIT: the event is published inside the workflow engine's own
 * transaction, and a broken workflow rolling that back says nothing about the enrolment itself.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OnboardingAutoStarter {

    private final OnboardingFlowRepository flowRepository;
    private final OnboardingPersonFactsReader factsReader;
    private final OnboardingInstanceService instanceService;
    private final ObjectProvider<InstituteSettingService> instituteSettingService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMPLETION, fallbackExecution = true)
    public void on(OnboardingStartSignal signal) {
        try {
            start(signal);
        } catch (Exception e) {
            log.warn("onboarding.auto_start_failed event={} instituteId={} userId={}: {}",
                    signal.event(), signal.instituteId(), signal.userId(), e.getMessage(), e);
        }
    }

    void start(OnboardingStartSignal signal) {
        List<OnboardingFlow> waiting = flowRepository.findAutoStartFlows(signal.instituteId()).stream()
                .filter(f -> waitsFor(OnboardingFlowRules.start(f), OnboardingFlowRules.audience(f), signal))
                .toList();
        if (waiting.isEmpty() || !onboardingEnabled(signal.instituteId())) return;

        OnboardingPersonFacts facts = factsReader.forSignal(signal);
        mostSpecific(waiting, facts).ifPresent(flow -> instanceService.autoStart(
                flow.getId(), signal.userId(), signal.instituteId(), signal.event().name(), signal.causeId()));
    }

    static boolean waitsFor(OnboardingStartRuleDTO rule, OnboardingAudienceRuleDTO audience,
                            OnboardingStartSignal signal) {
        if (rule == null || !signal.event().name().equals(rule.getOn())) return false;
        // Organisations found by the Lead Agent are cold prospects: like institute-wide lead
        // workflows, a flow only greets them when it names their own lead list.
        if (signal.coldLead() && (audience == null || audience.getAudienceIds() == null
                || audience.getAudienceIds().isEmpty())) {
            return false;
        }
        return signal.event() != OnboardingStartEvent.LEAD_STATUS_CHANGED
                || (rule.getLeadStatusKeys() != null && rule.getLeadStatusKeys().contains(signal.leadStatusKey()));
    }

    static Optional<OnboardingFlow> mostSpecific(List<OnboardingFlow> flows, OnboardingPersonFacts facts) {
        return flows.stream()
                .filter(f -> OnboardingAudienceMatcher.matches(OnboardingFlowRules.audience(f), facts))
                .max(Comparator.comparingInt(
                                (OnboardingFlow f) -> OnboardingAudienceMatcher.specificity(OnboardingFlowRules.audience(f)))
                        // Equally specific: the older flow wins, so the choice never flips.
                        .thenComparing(OnboardingFlow::getCreatedAt,
                                Comparator.nullsFirst(Comparator.reverseOrder())));
    }

    private boolean onboardingEnabled(String instituteId) {
        Object raw = instituteSettingService.getObject()
                .getSettingByInstituteIdAndKey(instituteId, SettingKeyEnums.ONBOARDING_SETTING.name());
        if (raw == null) return false;
        JsonNode enabled = objectMapper.valueToTree(raw).path("enabled");
        return enabled.asBoolean(false);
    }
}

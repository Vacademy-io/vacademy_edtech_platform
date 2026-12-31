package vacademy.io.admin_core_service.features.telephony.core;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.AiAgent;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.IvrNode;
import vacademy.io.admin_core_service.features.telephony.queue.repository.AiCallQueueItemRepository;

import java.time.Duration;
import java.time.Instant;

/**
 * Which AI agent answers an incoming call that reached an AI_AGENT step.
 *
 * <p>An institute running several outbound agents from one number has one menu, so every
 * callback went to the menu's agent, whoever had called: Kashi's general admission leads were
 * asked about the Bihar credit card scheme (2026-12-31). With the step's
 * {@code callbackToLastAgent} on, the agent that last called this person takes the call.
 */
@Component
@RequiredArgsConstructor
public class CallbackAgentResolver {

    private static final Logger log = LoggerFactory.getLogger(CallbackAgentResolver.class);

    static final Duration LOOKBACK = Duration.ofDays(30);

    private final AiCallQueueItemRepository queueRepo;
    private final AiAgentService agentService;

    /** The step's own agent unless the switch is on and a still enabled agent called this person. */
    public String agentFor(IvrNode node, String instituteId, String callerNumber) {
        String menuAgent = node.getAiAgentId();
        if (!Boolean.TRUE.equals(node.getCallbackToLastAgent())) return menuAgent;
        String digits = callerNumber == null ? "" : callerNumber.replaceAll("[^0-9]", "");
        if (digits.length() < 10) return menuAgent;
        try {
            return queueRepo.findLastDialledAgent(instituteId, digits.substring(digits.length() - 10),
                            Instant.now().minus(LOOKBACK))
                    .stream()
                    .filter(id -> id != null && !id.isBlank())
                    .findFirst()
                    .flatMap(id -> agentService.find(id, instituteId))
                    .filter(a -> Boolean.TRUE.equals(a.getEnabled()))
                    .map(AiAgent::getId)
                    .orElse(menuAgent);
        } catch (Exception e) {
            // The caller is on the line: a failed lookup must not drop the call.
            log.warn("inbound AI: last-agent lookup failed for institute {}: {}", instituteId, e.getMessage());
            return menuAgent;
        }
    }
}

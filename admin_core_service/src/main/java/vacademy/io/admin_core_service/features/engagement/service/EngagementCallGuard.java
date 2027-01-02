package vacademy.io.admin_core_service.features.engagement.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * The last check before an AI call the engagement engine queued is dialled (S4). Calls wait in the
 * queue for hours or days (the next calling shift, a busy line), and the lead can
 * change meanwhile: they opted out, the CRM marked them Lost, they were deleted, or they
 * showed interest and were handed to a counsellor (D10: the AI stays silent from then on). Leaving an
 * engine expires the engine's own actions, not what is already in the call queue, so this check is
 * what keeps those calls from going out. Converted is left to the engines (a learner engine keeps
 * converted learners).
 *
 * <p>Only calls the engine queued ({@link #ENGINE_SOURCES}): a call a person placed or a workflow node
 * queued is that person's or that workflow's decision.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class EngagementCallGuard {

    /**
     * ai_call_queue.source of the calls the engine plans. Not ENGINE_CALLBACK: despite the name, every AI
     * callback a person asked for on any call (a bulk campaign, a workflow) is queued under it, and those
     * stay with their callers (a handed-over lead with a counsellor is skipped by the dialler anyway).
     */
    public static final Set<String> ENGINE_SOURCES = Set.of("ENGAGEMENT_ENGINE");

    private final PolicyGate policyGate;

    /** True for a queue item the engine created. */
    public static boolean isEngineCall(String queueSource) {
        return queueSource != null && ENGINE_SOURCES.contains(queueSource);
    }

    /**
     * Why this lead must not get the engine's AI call now, in words for the queue's status column, or
     * null when the call may go. A lookup failure lets the call go: the dialler's own checks still run.
     */
    public String blockReason(String instituteId, String responseId) {
        return blockReason(instituteId, responseId, null);
    }

    /**
     * As above, for the call of one engine action ({@code sourceRef}, the queue item's source_ref). A demo
     * does not stop the call of an engine set on purpose to keep leads after a meeting
     * (channels.exitOnMeetingBooked = false, for reminders before it), as at decision time.
     */
    public String blockReason(String instituteId, String responseId, String sourceRef) {
        if (instituteId == null || responseId == null || responseId.isBlank()) return null;
        PolicyGate.LeadBlock block;
        try {
            block = policyGate.leadBlock(instituteId, responseId);
            if (block == PolicyGate.LeadBlock.DEMO && keepsLeadsWithMeetings(sourceRef)) return null;
        } catch (RuntimeException e) {
            log.warn("Engine call guard lookup failed for lead {}: {}", responseId, e.getMessage());
            return null;
        }
        return reason(block);
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private vacademy.io.admin_core_service.features.engagement.repository.EngagementActionRepository actionRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository engineRepository;

    private boolean keepsLeadsWithMeetings(String actionId) {
        if (actionId == null || actionRepository == null || engineRepository == null) return false;
        return actionRepository.findById(actionId)
                .flatMap(a -> engineRepository.findById(a.getEngineId()))
                .map(PolicyGate::keepsLeadsWithMeetings)
                .orElse(false);
    }

    static String reason(PolicyGate.LeadBlock block) {
        if (block == null) return null;
        return switch (block) {
            case OPTED_OUT -> "Not called: the lead opted out of messages from the engagement engines.";
            // A converted lead with an account may be a learner an engine still serves (onboarding,
            // renewals): the engine's own exit rules decide that, not the queue.
            case CONVERTED -> null;
            case LOST -> "Not called: the lead was marked Lost or Not interested.";
            case DEMO -> "Not called: a demo is booked or was held with the lead, so sales owns it (N2.6).";
            case EXITED -> "Not called: the lead was deleted, or handed to a counsellor as interested, so the AI "
                    + "no longer contacts it.";
        };
    }
}

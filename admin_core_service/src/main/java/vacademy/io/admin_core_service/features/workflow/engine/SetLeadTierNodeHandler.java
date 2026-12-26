package vacademy.io.admin_core_service.features.workflow.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.service.LeadTierService;
import vacademy.io.admin_core_service.features.audience.service.UserLeadProfileService;
import vacademy.io.admin_core_service.features.workflow.entity.NodeTemplate;
import vacademy.io.admin_core_service.features.workflow.enums.NodeType;

import java.util.HashMap;
import java.util.Map;

/**
 * SET_LEAD_TIER workflow node — the tier counterpart of {@link SetLeadStatusNodeHandler}.
 * Sets the lead's tier (HOT / WARM / COLD or one of the institute's custom tier keys), e.g.
 * {@code CALL_AI -> CONDITION(#ctx['callDisposition']=='Interested') -> SET_LEAD_TIER(HOT)}.
 *
 * <p>Config carries a single {@code tierKey}. The lead's user is resolved from the lead
 * ({@code responseId} / {@code leadId} -> {@code audience_response.user_id}), falling back to
 * {@code leadUserId} / {@code userId} in the context. An unknown tier key is a builder/config
 * mismatch: we warn and no-op rather than fail the run. The write goes through
 * {@link UserLeadProfileService#updateLeadTier}, which fires LEAD_STATUS_CHANGED (changeType TIER).</p>
 *
 * <p>This node never pauses — it returns a plain change-map so the engine continues traversal.</p>
 */
@Component
@RequiredArgsConstructor
public class SetLeadTierNodeHandler implements NodeHandler {

    private static final Logger log = LoggerFactory.getLogger(SetLeadTierNodeHandler.class);

    private final AudienceResponseRepository audienceResponseRepository;
    private final StepInstituteGuard instituteGuard;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * Field-injected with {@code @Lazy} to break the init-time bean cycle SetLeadStatusNodeHandler
     * guards against: SET_LEAD_TIER -> UserLeadProfileService -> WorkflowTriggerService ->
     * WorkflowEngineService -> NodeHandlerRegistry -> SET_LEAD_TIER. Only used inside
     * {@link #handle}, so a lazily-resolved proxy is correct.
     */
    @Autowired
    @Lazy
    private UserLeadProfileService userLeadProfileService;

    /** @Lazy for symmetry and so this handler adds no init-time edge into the audience graph. */
    @Autowired
    @Lazy
    private LeadTierService leadTierService;

    @Override
    public boolean supports(String nodeType) {
        return "SET_LEAD_TIER".equalsIgnoreCase(nodeType);
    }

    @Override
    public Map<String, Object> handle(Map<String, Object> context,
                                      String nodeConfigJson,
                                      Map<String, NodeTemplate> nodeTemplates,
                                      int countProcessed) {
        Map<String, Object> out = new HashMap<>();

        String rawTier = readConfig(nodeConfigJson, "tierKey");
        String tierKey = isBlank(rawTier) ? null : rawTier.trim().toUpperCase();
        StepInstituteGuard.Step step = instituteGuard.step(NodeType.SET_LEAD_TIER);
        String instituteId = step.institute("instituteId", str(context.get("instituteId")));
        // "eventId" is the AUDIENCE id, not the lead, so it is deliberately NOT a fallback.
        String responseId = firstNonBlank(str(context.get("responseId")), str(context.get("leadId")));

        if (tierKey == null) {
            log.warn("SET_LEAD_TIER node: no tierKey configured — skipping (institute {}, lead {})",
                    instituteId, responseId);
            out.put("leadTierSkipped", "no_tier_key");
            return out;
        }
        String userId = resolveLeadUserId(context, responseId, step);
        if (isBlank(instituteId) || isBlank(userId)) {
            log.warn("SET_LEAD_TIER node: missing instituteId ({}) or lead user ({}) in context — skipping tierKey {}",
                    instituteId, userId, tierKey);
            out.put("leadTierSkipped", "missing_context");
            return out;
        }

        // The tier is kept on this person's profile in the institute: the lead is one of the institute's.
        String refusal = step.check();
        if (refusal != null) {
            instituteGuard.logRefusal(context, NodeType.SET_LEAD_TIER, refusal);
            out.put("error", refusal);
            return out;
        }

        try {
            if (!leadTierService.isKnownTier(instituteId, tierKey)) {
                log.warn("SET_LEAD_TIER node: no lead tier with key '{}' for institute {} — no-op for lead {}",
                        tierKey, instituteId, userId);
                out.put("leadTierSkipped", "tier_not_found");
                out.put("tierKey", tierKey);
                return out;
            }
            userLeadProfileService.updateLeadTier(userId, instituteId, tierKey);
            log.info("SET_LEAD_TIER node: lead user {} -> tier '{}' for institute {}", userId, tierKey, instituteId);
            out.put("leadTierChanged", true);
            out.put("tierKey", tierKey);
        } catch (Exception ex) {
            log.warn("SET_LEAD_TIER node: failed to set tier '{}' for lead user {}: {}",
                    tierKey, userId, ex.getMessage());
            out.put("leadTierSkipped", "change_failed");
            out.put("tierKey", tierKey);
        }
        return out;
    }

    /**
     * The lead's own user: audience_response.user_id when the lead is known, else the context's.
     * {@code step} is told which of the two the answer came from.
     */
    private String resolveLeadUserId(Map<String, Object> context, String responseId, StepInstituteGuard.Step step) {
        if (!isBlank(responseId)) {
            try {
                String fromLead = audienceResponseRepository.findById(responseId)
                        .map(AudienceResponse::getUserId).orElse(null);
                if (!isBlank(fromLead)) {
                    step.usesFirstOf(context, "responseId", RecordInstituteResolver.Kind.LEAD, "responseId", "leadId");
                    return fromLead;
                }
            } catch (Exception e) {
                log.debug("SET_LEAD_TIER node: lead {} lookup failed: {}", responseId, e.getMessage());
            }
        }
        step.usesFirstOf(context, "userId", RecordInstituteResolver.Kind.PERSON, "leadUserId", "userId");
        return firstNonBlank(str(context.get("leadUserId")), str(context.get("userId")));
    }

    private String readConfig(String json, String key) {
        if (json == null || json.isBlank()) return null;
        try {
            JsonNode v = objectMapper.readTree(json).get(key);
            return v == null || v.isNull() ? null : v.asText();
        } catch (Exception e) {
            return null;
        }
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private String firstNonBlank(String... vals) {
        for (String v : vals) {
            if (v != null && !v.isBlank() && !"null".equals(v)) return v;
        }
        return null;
    }

    private boolean isBlank(String s) {
        return s == null || s.isBlank() || "null".equals(s);
    }
}

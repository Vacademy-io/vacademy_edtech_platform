package vacademy.io.admin_core_service.features.onboarding.autostart;

import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStartEvent;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.institute.entity.Institute;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * One platform event that may start an onboarding flow, reduced to plain ids. Built on the
 * emitting thread, because a workflow context can hold entities that are not safe to read once
 * their transaction is over.
 */
public record OnboardingStartSignal(
        OnboardingStartEvent event,
        String instituteId,
        String userId,
        List<String> packageSessionIds,
        String subOrgId,
        String audienceId,
        String leadId,
        String leadStatusKey,
        String userPlanId,
        boolean coldLead) {

    public static Optional<OnboardingStartSignal> from(String eventName, String eventId, String instituteId,
                                                       Map<String, Object> ctx, boolean coldLead) {
        Optional<OnboardingStartEvent> event = OnboardingStartEvent.fromPlatformEvent(eventName);
        if (event.isEmpty() || instituteId == null || instituteId.isBlank() || ctx == null) return Optional.empty();
        String userId = firstText(
                ctx.get("user") instanceof UserDTO u ? u.getId() : null,
                ctx.get("userId"), ctx.get("leadUserId"), ctx.get("studentUserId"));
        if (userId == null) return Optional.empty();
        String subOrgId = firstText(ctx.get("subOrgId"),
                ctx.get("subOrg") instanceof Institute org ? org.getId() : null);
        String audienceId = event.get() == OnboardingStartEvent.LEAD_RECEIVED
                ? firstText(ctx.get("audienceId"), eventId)
                : firstText(ctx.get("audienceId"));
        return Optional.of(new OnboardingStartSignal(event.get(), instituteId, userId,
                ids(ctx.get("packageSessionIds")), subOrgId, audienceId,
                firstText(ctx.get("leadId"), ctx.get("responseId")),
                firstText(ctx.get("newStatus")), firstText(ctx.get("userPlanId")), coldLead));
    }

    /**
     * What this start is about. The same cause never starts the same flow twice for a person, but
     * a new one can: joining next year's batch restarts a yearly re-enrolment flow.
     */
    public String causeId() {
        return switch (event) {
            case ENROLLED -> packageSessionIds.isEmpty() ? instituteId : packageSessionIds.get(0);
            case PAYMENT_RECEIVED -> userPlanId != null ? userPlanId : instituteId;
            case LEAD_RECEIVED -> audienceId != null ? audienceId : instituteId;
            case LEAD_STATUS_CHANGED -> leadId != null ? leadId : instituteId;
        };
    }

    /** Contexts carry one id, a comma-separated string, or a collection. */
    private static List<String> ids(Object raw) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (raw instanceof Collection<?> c) {
            c.forEach(v -> addIds(out, v));
        } else {
            addIds(out, raw);
        }
        return List.copyOf(out);
    }

    private static void addIds(LinkedHashSet<String> out, Object v) {
        if (v == null) return;
        for (String part : v.toString().split(",")) {
            if (!part.isBlank()) out.add(part.trim());
        }
    }

    private static String firstText(Object... values) {
        for (Object v : values) {
            if (v != null && !v.toString().isBlank()) return v.toString().trim();
        }
        return null;
    }
}

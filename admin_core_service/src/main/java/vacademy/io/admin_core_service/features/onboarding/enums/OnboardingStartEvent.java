package vacademy.io.admin_core_service.features.onboarding.enums;

import java.util.Optional;

/** The moments that can start a flow, mapped from the platform events that already exist. */
public enum OnboardingStartEvent {
    /** Someone joined a batch, directly or through a sub-organisation. */
    ENROLLED,
    PAYMENT_RECEIVED,
    LEAD_RECEIVED,
    LEAD_STATUS_CHANGED;

    public static Optional<OnboardingStartEvent> fromPlatformEvent(String eventName) {
        if (eventName == null) return Optional.empty();
        return switch (eventName) {
            case "LEARNER_BATCH_ENROLLMENT", "SUB_ORG_MEMBER_ENROLLMENT" -> Optional.of(ENROLLED);
            case "PAYMENT_SUCCESS" -> Optional.of(PAYMENT_RECEIVED);
            case "AUDIENCE_LEAD_SUBMISSION" -> Optional.of(LEAD_RECEIVED);
            case "LEAD_STATUS_CHANGED" -> Optional.of(LEAD_STATUS_CHANGED);
            default -> Optional.empty();
        };
    }
}

package vacademy.io.admin_core_service.features.journey_status.service;

/**
 * A learner-in-batch's journey status changed (published by {@link JourneyStatusService#apply}).
 * Listeners must not change journey status themselves and should act after commit.
 */
public record JourneyStatusChangedEvent(String instituteId, String userId, String packageSessionId, String fromKey,
                                        String fromKind, String toKey, String toKind, String source) {}

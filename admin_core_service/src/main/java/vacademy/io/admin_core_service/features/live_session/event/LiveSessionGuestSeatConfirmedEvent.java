package vacademy.io.admin_core_service.features.live_session.event;

/**
 * A public-form registrant's seat was just confirmed: a new registration on a free class, or a
 * registration on a paid class that has just been paid. Published inside the transaction that
 * made the change; the confirmation message is sent after that transaction commits.
 */
public record LiveSessionGuestSeatConfirmedEvent(String registrationId) {
}

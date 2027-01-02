package vacademy.io.notification_service.features.firebase_notifications.rules;

/** What really happened to one push for one person. */
public enum PushOutcome {
    SENT(null),
    /** Waiting for quiet hours to end, or to be grouped. */
    HELD(null),
    TURNED_OFF("This push is turned off in the institute's settings"),
    NO_KEY("Push notifications are not set up for this institute"),
    NO_DEVICE("This person has no device with notifications on"),
    FAILED("The push service did not accept the message");

    /** Why it did not go out; null when it did or will. */
    public final String reason;

    PushOutcome(String reason) {
        this.reason = reason;
    }

    public boolean accepted() {
        return reason == null;
    }
}

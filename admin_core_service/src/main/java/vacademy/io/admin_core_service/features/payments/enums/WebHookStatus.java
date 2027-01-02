package vacademy.io.admin_core_service.features.payments.enums;

public enum WebHookStatus {
    RECEIVED,
    PROCESSED,
    FAILED,
    /**
     * Not a payment of a Vacademy checkout (the gateway account is shared with another site or
     * app, or the event is not about a payment): nothing to do, and not an error.
     */
    IGNORED
}
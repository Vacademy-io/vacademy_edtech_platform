package vacademy.io.admin_core_service.features.zoho_crm;

/** A Zoho request that did not succeed. The message is safe to show an admin. */
public class ZohoCrmException extends RuntimeException {

    private final boolean reconnectNeeded;
    private final boolean retryable;

    public ZohoCrmException(String message, boolean reconnectNeeded, boolean retryable) {
        super(message);
        this.reconnectNeeded = reconnectNeeded;
        this.retryable = retryable;
    }

    /** Zoho no longer accepts the saved sign-in; only connecting again fixes it. */
    public boolean isReconnectNeeded() {
        return reconnectNeeded;
    }

    public boolean isRetryable() {
        return retryable;
    }
}

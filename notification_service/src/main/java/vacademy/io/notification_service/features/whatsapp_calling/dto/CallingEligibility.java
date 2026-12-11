package vacademy.io.notification_service.features.whatsapp_calling.dto;

import lombok.Builder;
import lombok.Data;

/**
 * Everything the Inbox needs to decide what the call icon does for one conversation: is calling
 * switched on for the number, and may we ring this person yet.
 */
@Data
@Builder
public class CallingEligibility {
    /** False when the institute has no direct Meta connection (calls cannot work at all). */
    private boolean available;
    /** Why calling is unavailable, when it is. */
    private String unavailableReason;
    /** Calling switched on for the number at Meta; null when Meta could not be asked. */
    private Boolean callingEnabled;
    /** Meta's reason it could not be asked (or could not be enabled). */
    private String settingsError;
    /** no_permission | temporary | permanent */
    private String permission;
    /** Epoch seconds the temporary permission lapses; null when permanent or none. */
    private Long permissionExpiresAt;
    private boolean canStartCall;
    private boolean canRequestPermission;
    /**
     * Set when a permission request sent after the caller's "asked at" moment was refused by
     * WhatsApp on delivery (Meta accepts the send first and reports the refusal on a later webhook).
     */
    private String permissionRequestErrorCode;
    private String permissionRequestErrorMessage;
}

package vacademy.io.admin_core_service.features.whatsapp_account_alert.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Sent by notification_service when the provider rejects a message for an account-level reason. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class WhatsAppAccountAlertRequest {
    private String instituteId;
    /** Provider error code, e.g. 131042 (payment), 131031 (account restricted), 131045 (number registration). */
    private String errorCode;
    private String errorMessage;
    /** The institute's sending number as the provider reports it, digits only; may be empty. */
    private String businessPhoneNumber;
    /** ISO-8601 instant of the rejected message. */
    private String failedAt;
}

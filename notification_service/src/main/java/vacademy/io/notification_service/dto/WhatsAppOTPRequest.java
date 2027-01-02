package vacademy.io.notification_service.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class WhatsAppOTPRequest {
    private String phoneNumber;
    private String instituteId;
    private String templateName;
    private String languageCode;
    private String settingJson; // Template configuration JSON with parameters
    /**
     * Optional META or WATI: send from that linked account when the institute has more
     * than one. Blank keeps the institute's active provider, as every existing caller does.
     */
    private String provider;
    /** Channel id of the institute's WhatsApp number to send from; blank = the active one. */
    private String senderChannelId;
}

package vacademy.io.auth_service.feature.auth.dto;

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
    private String settingJson; // Template configuration JSON
    /** Channel id of the institute's WhatsApp number to send from; blank = the active one. */
    private String senderChannelId;
}

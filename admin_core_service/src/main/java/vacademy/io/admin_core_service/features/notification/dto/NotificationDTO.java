package vacademy.io.admin_core_service.features.notification.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.PropertyNamingStrategy;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

import java.util.List;

@Data
@JsonNaming(PropertyNamingStrategy.SnakeCaseStrategy.class)
public class NotificationDTO {
    private String body;
    private String notificationType;
    private String subject;
    private String source;
    private String sourceId;
    /** Optional. Null means UTILITY_EMAIL. Commercial types get the unsubscribe footer. */
    private String emailType;
    private List<NotificationToUserDTO> users;
    /**
     * Template the body was built from, passed on as the unified send logTemplateName so the
     * timeline can show it. Never serialised: the legacy notification endpoints do not know it.
     */
    @JsonIgnore
    private String templateName;
    /** Copy recipients for this send, and "CC" or "BCC". Empty keeps the institute CC settings. */
    @JsonIgnore
    private List<String> cc;
    @JsonIgnore
    private String ccMode;
}

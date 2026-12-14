package vacademy.io.admin_core_service.features.learner_reports.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

/**
 * When and how the automatic learner and parent reports go out (Learning Reports, Report
 * settings). Saved under the LMS_AUTO_REPORT_SETTING institute setting. Which reports, to whom
 * and how often stays in notification_setting, as the popup always saved it.
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class AutoReportSettingConfig {

    public static final String SETTING_KEY = "LMS_AUTO_REPORT_SETTING";

    /**
     * Off until an admin turns it on. Older institutes carry report settings that were created
     * with everything ticked; they must not start mailing families on deploy.
     */
    private boolean enabled = false;

    /** 0 to 23, in {@link #timezone}. */
    private int hour = 8;

    private String timezone = "Asia/Kolkata";

    /** The institute email sender (EMAIL_SETTING key); the utility sender when not set up. */
    private String emailType = "UTILITY_EMAIL";

    /** Approved WhatsApp template with a document header; WhatsApp is skipped without one. */
    private String whatsappTemplate;

    private String whatsappLanguage = "en";
}

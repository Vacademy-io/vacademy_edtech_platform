package vacademy.io.notification_service.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * An email one-time code sent from a chosen sender, optionally in an institute's own template.
 * Used by lead-list contact verification, where the admin picks both on the list.
 *
 * Every field except {@code to} and {@code instituteId} is optional, and a blank one means
 * "do what the standard OTP email does": the utility sender, the built-in body and subject.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class CustomEmailOtpRequest {
    private String to;
    private String instituteId;
    /** Key of the sender in the institute EMAIL_SETTING, e.g. UTILITY_EMAIL. */
    private String emailType;
    /** May carry {{otp}} and {{institute_name}}. */
    private String subject;
    /** HTML with an {{otp}} placeholder. Without one the built-in body is used. */
    private String htmlBody;
    /** Recipient name for {{name}}; optional. */
    private String name;
    /** Calling feature, stored on the OTP row and the notification log. */
    private String service;
}

package vacademy.io.auth_service.feature.login_link.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/** Sign-in by one-time code for the learner a link was made for. {@code otp} only on the second call. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonIgnoreProperties(ignoreUnknown = true)
public record LinkOtpRequest(String username, String instituteId, String otp, String clientName, String deviceType) {
}

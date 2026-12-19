package vacademy.io.admin_core_service.features.applications.link;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/** Tokens for a brand-new applicant; for anyone else only the username, and they sign in with a code. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ApplyResultDTO(long applicationNumber, String username, String accessToken, String refreshToken) {
}

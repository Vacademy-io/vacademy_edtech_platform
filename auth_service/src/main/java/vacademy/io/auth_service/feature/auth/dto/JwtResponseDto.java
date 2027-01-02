package vacademy.io.auth_service.feature.auth.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import vacademy.io.auth_service.feature.second_step.dto.SupportPass;

import java.util.List;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class JwtResponseDto {
    private String accessToken;
    private String refreshToken;

    // Session-limit fields — false/null on all normal logins (backward compatible)
    // Existing fields keep their original camelCase serialization (no @JsonNaming)
    @Builder.Default
    @JsonProperty("session_limit_exceeded")
    private boolean sessionLimitExceeded = false;

    @JsonProperty("active_sessions")
    private List<ActiveSessionDTO> activeSessions;

    // Learner registration only: true when the e-mail or phone already belonged to an
    // account that must sign in itself, so no tokens were issued. Omitted otherwise.
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("account_exists")
    private Boolean accountExists;

    // Two-step sign-in. All omitted unless a second step is asked for; then no tokens are sent.
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("second_step_required")
    private Boolean secondStepRequired;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("challenge")
    private String challenge;

    /** EMAIL, WHATSAPP, TOTP, RECOVERY: the ways this user can meet the step. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("methods")
    private List<String> methods;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("email_hint")
    private String emailHint;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("phone_hint")
    private String phoneHint;

    /** Seconds the challenge stays valid. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("expires_in")
    private Integer expiresIn;

    /** Sent once, after a passed step with remember_device: present it as X-Sign-In-Device next time. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("device_trust")
    private String deviceTrust;

    /** True on a challenge that the platform's support team can meet too; the same for every account. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("support_sign_in")
    private Boolean supportSignIn;

    /** What is left of the support pass this sign-in used. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("support_pass")
    private SupportPass supportPass;
}

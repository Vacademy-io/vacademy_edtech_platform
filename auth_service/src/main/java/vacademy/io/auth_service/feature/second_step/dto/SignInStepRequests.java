package vacademy.io.auth_service.feature.second_step.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/** Request bodies of the second-step routes. */
public final class SignInStepRequests {

    private SignInStepRequests() {
    }

    public record Send(@JsonProperty("challenge") String challenge, @JsonProperty("channel") String channel) {
    }

    public record Verify(@JsonProperty("challenge") String challenge, @JsonProperty("method") String method,
                         @JsonProperty("code") String code,
                         @JsonProperty("remember_device") Boolean rememberDevice,
                         @JsonProperty("device_label") String deviceLabel) {
    }

    /** Support sign-in: the three bodies print nothing, whatever they hold. */
    public record SupportSend(@JsonProperty("challenge") String challenge, @JsonProperty("email") String email) {
        @Override
        public String toString() {
            return "SupportSend()";
        }
    }

    public record SupportVerify(@JsonProperty("challenge") String challenge, @JsonProperty("code") String code,
                                @JsonProperty("reason") String reason) {
        @Override
        public String toString() {
            return "SupportVerify()";
        }
    }

    public record SupportContinue(@JsonProperty("challenge") String challenge,
                                  @JsonProperty("support_pass") String supportPass,
                                  @JsonProperty("reason") String reason) {
        @Override
        public String toString() {
            return "SupportContinue()";
        }
    }

    /** A fresh code proving a change to the user's own settings. */
    public record Proof(@JsonProperty("method") String method, @JsonProperty("code") String code) {
    }

    public record OwnCode(@JsonProperty("channel") String channel,
                          @JsonProperty("institute_id") String instituteId) {
    }

    public record Code(@JsonProperty("code") String code) {
    }

    public record Reason(@JsonProperty("reason") String reason) {
    }

    /** Ends a support pass and, when asked, the logins opened with support sign-in on its accounts. */
    public record EndPass(@JsonProperty("reason") String reason, @JsonProperty("end_logins") Boolean endLogins) {
        @Override
        public String toString() {
            return "EndPass(endLogins=" + endLogins + ")";
        }
    }

    public record Pause(@JsonProperty("until") Instant until, @JsonProperty("reason") String reason) {
    }
}

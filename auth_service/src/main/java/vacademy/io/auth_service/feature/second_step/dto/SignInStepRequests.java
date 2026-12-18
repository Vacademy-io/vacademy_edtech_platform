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

    public record Pause(@JsonProperty("until") Instant until, @JsonProperty("reason") String reason) {
    }
}

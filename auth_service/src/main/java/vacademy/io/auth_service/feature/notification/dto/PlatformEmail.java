package vacademy.io.auth_service.feature.notification.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/** One mail from the platform itself, for no institute. Prints its source only: the text may carry a code. */
public record PlatformEmail(@JsonProperty("to") String to, @JsonProperty("subject") String subject,
                            @JsonProperty("body") String body, @JsonProperty("source") String source) {

    @Override
    public String toString() {
        return "PlatformEmail(source=" + source + ")";
    }
}

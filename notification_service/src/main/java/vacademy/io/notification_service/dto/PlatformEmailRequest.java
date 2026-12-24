package vacademy.io.notification_service.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** One mail from the platform itself, for no institute. Prints its source only: the text may carry a code. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PlatformEmailRequest(@JsonProperty("to") String to, @JsonProperty("subject") String subject,
                                   @JsonProperty("body") String body, @JsonProperty("source") String source) {

    @Override
    public String toString() {
        return "PlatformEmailRequest(source=" + source + ")";
    }
}

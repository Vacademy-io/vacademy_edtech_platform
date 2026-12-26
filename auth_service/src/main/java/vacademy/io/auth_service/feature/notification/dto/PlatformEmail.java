package vacademy.io.auth_service.feature.notification.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * One mail from the platform itself, for no institute. Prints its source only: the text may carry a code.
 * {@code keepText} false asks that the message log keeps a note in place of the text.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PlatformEmail(@JsonProperty("to") String to, @JsonProperty("subject") String subject,
                            @JsonProperty("body") String body, @JsonProperty("source") String source,
                            @JsonProperty("keep_text") Boolean keepText) {

    /** A mail whose text the message log keeps. */
    public PlatformEmail(String to, String subject, String body, String source) {
        this(to, subject, body, source, null);
    }

    @Override
    public String toString() {
        return "PlatformEmail(source=" + source + ")";
    }
}

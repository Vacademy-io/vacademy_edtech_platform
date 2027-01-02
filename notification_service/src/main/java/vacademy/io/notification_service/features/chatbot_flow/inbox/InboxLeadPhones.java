package vacademy.io.notification_service.features.chatbot_flow.inbox;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** admin_core's answer: keep only the chats with these numbers, or every chat but them. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record InboxLeadPhones(@JsonProperty("mode") String mode,
                              @JsonProperty("last10s") List<String> last10s,
                              @JsonProperty("truncated") boolean truncated) {

    public boolean exclude() {
        return "EXCLUDE".equals(mode);
    }
}

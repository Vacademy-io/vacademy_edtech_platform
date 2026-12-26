package vacademy.io.admin_core_service.features.inbox_lead.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.Set;

/**
 * @param mode      INCLUDE: keep only chats with these numbers; EXCLUDE: keep every other chat
 * @param last10s   the last 10 digits of each number
 * @param truncated more leads matched than are returned; the newest are
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record InboxLeadPhonesDTO(Mode mode, Set<String> last10s, boolean truncated) {
    public enum Mode {INCLUDE, EXCLUDE}
}

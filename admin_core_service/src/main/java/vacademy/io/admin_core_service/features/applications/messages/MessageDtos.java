package vacademy.io.admin_core_service.features.applications.messages;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

/** What the "Messages to families" section reads and saves. */
public final class MessageDtos {

    private MessageDtos() {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Plan(String language, String timeZone, boolean inviteOn, boolean inviteEverybody, int inviteAfterDays,
                       int inviteEveryDays, List<String> inviteStopStages, boolean inviteThenStaff) {
    }

    /** id is null for a new one. Everything after body is told by the server. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Item(String id, Moment moment, String stepId, int afterDays, boolean on, boolean byWhatsapp, boolean byEmail,
                       String subject, String body, String whatsappStatus, boolean olderWordingInUse, long sent, long failed) {
    }

    /** @param whatsapp META, another provider, or null when WhatsApp is not connected */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Settings(int version, boolean saved, Plan plan, List<Item> messages, String whatsapp, long openEnquiries) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Save(int version, Plan plan, List<Item> messages) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record TestResult(String channel, boolean sent, String sentTo, String error) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Person(boolean paused, List<MessageLog.Sent> messages) {
    }
}
